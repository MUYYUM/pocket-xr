#!/usr/bin/env python3
"""Pocket XR PC helper for Linux and macOS (PC screens, and PC VR on Linux).

The Windows helper (../PocketXrPcHelper.cs) has a counterpart here, for a Linux PC, a Steam Deck in Desktop Mode or a
Mac that streams its screen to Pocket XR with Sunshine (Apollo is Windows-only). It speaks the same protocol on the
same port, so the phone needs nothing new:

  UDP 47610  "POCKETXR-FIND 1"  ->  "POCKETXR-HERE 1 47610 <computer name> <Sunshine ports>"
             (ports comma-separated, e.g. 47989,48989,49989: one Sunshine per PC screen; mDNS can be blocked, as on
             SteamOS, so the phone learns them here)
  TCP 47610  one JSON line in, one out:
    {"op":"pair","phone":"<name>"}   asks this computer's user (a dialog); {"ok":true,"token":...} or {"ok":false,...}
    {"op":"apollo-pin","token","pin","name","port"}
        types the phone's pairing PIN into Sunshine's web API (Basic sign-in, the login the setup saved), so pairing
        needs no PIN typed; {"ok":true} or {"ok":false,"why":...}. With one Sunshine per PC screen (Linux, the Pocket
        XR PC Screens app), the new pairing is then copied to the other Sunshines (they share one certificate), so
        PC screens 2 and 3 connect with no PIN.
    {"op":"screens-setup",...}       {"ok":false,"why":...}: on Linux and macOS the setup is pocketxr-pc-screens.sh
    {"op":"status"|"start","token","alvr":"<the phone's ALVR name>"}
        {"ok":true,"steam":bool,"alvr":bool,"steamvr":"off|starting|ready",...}. PC VR on Linux, as on Windows: start
        installs Pocket XR's own ALVR streamer if needed (downloaded once, checked against its SHA-256), registers it
        with SteamVR, trusts the phone and sets what the glasses need, then starts SteamVR. macOS has no SteamVR:
        "steam":false there.
    {"op":"idr","token"}             asks ALVR for a fresh full frame (the phone's freeze guard)

Phones are allowed once (tokens in ~/.config/pocketxr/pc-helper.json); the Sunshine login is in
~/.config/pocketxr/sunshine-login.json (this user only, mode 600). Python 3 standard library only.

Run: python3 pocketxr_pc_helper.py   (the setup starts it at sign-in: systemd user service, or a LaunchAgent)
"""

import base64
import hashlib
import hmac
import json
import os
import platform
import secrets
import shutil
import socket
import ssl
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.request

PORT = 47610
CONFIG_DIR = os.path.expanduser("~/.config/pocketxr")
TOKENS = os.path.join(CONFIG_DIR, "pc-helper.json")
LOGIN = os.path.join(CONFIG_DIR, "sunshine-login.json")
LOG = os.path.join(CONFIG_DIR, "pc-helper.log")
SCREENS = os.path.join(CONFIG_DIR, "screens.json")  # {"app", "ports": [47989, ...], "virtual"}: by the setup
BASE_PORT = 47989
NAME = socket.gethostname().split(".")[0]
_lock = threading.Lock()


def log(text):
    try:
        os.makedirs(CONFIG_DIR, exist_ok=True)
        with open(LOG, "a", encoding="utf-8") as f:
            f.write(time.strftime("%H:%M:%S ") + text + "\n")
    except OSError:
        pass


def load_tokens():
    try:
        with open(TOKENS, encoding="utf-8") as f:
            return json.load(f).get("phones", [])
    except (OSError, ValueError):
        return []


def known(token):
    return bool(token) and any(p.get("token") == token for p in load_tokens())


# Protocol v2 (Dec 2026, pc-helper/PROTOCOL-V2.md): the phone's token never crosses the network after pairing. The phone
# says {"op":"hello","v":2}, gets a nonce, and sends {"v":2,"id":sha256(token),"body":<request JSON string>,
# "auth":HMAC-SHA256(token, nonce + "\n" + body)} on the same connection.
def token_id(token):
    return hashlib.sha256(token.encode()).hexdigest()


def sign(token, nonce, body):
    return hmac.new(token.encode(), (nonce + "\n" + body).encode(), hashlib.sha256).hexdigest()


def token_by_id(token_id_hex):
    if not token_id_hex:
        return None
    for p in load_tokens():
        t = p.get("token")
        if t and hmac.compare_digest(token_id(t), str(token_id_hex).lower()):
            return t
    return None


def uses_v2(token):
    return bool(token) and any(p.get("token") == token and p.get("v2") for p in load_tokens())


def mark_v2(token):
    with _lock:
        phones = load_tokens()
        for p in phones:
            if p.get("token") == token and not p.get("v2"):
                p["v2"] = True
                with open(TOKENS, "w", encoding="utf-8") as f:
                    json.dump({"phones": phones}, f)
                os.chmod(TOKENS, 0o600)
                return


def self_check():
    t = "0123456789abcdef0123456789abcdef"
    return (token_id(t) == "3eb1bd439947eb762998e566ccc2e099c791118b2f40579cc4f7da2b5061b7f9" and
            sign(t, "00112233445566778899aabbccddeeff", '{"op":"status"}') ==
            "7b5aa916a838a81cbd3415c3357c4dc0a3b964540b6dce70c7ab6ab975b092f8")


def add_phone(phone):
    with _lock:
        phones = load_tokens()
        token = secrets.token_hex(16)
        phones.append({"name": phone, "token": token})
        os.makedirs(CONFIG_DIR, exist_ok=True)
        with open(TOKENS, "w", encoding="utf-8") as f:
            json.dump({"phones": phones}, f)
        os.chmod(TOKENS, 0o600)
        return token


def ask(question):
    """Yes or no from this computer's user: a dialog (osascript, zenity or kdialog); no dialog tool means no."""
    try:
        if platform.system() == "Darwin":
            script = 'display dialog %s buttons {"No", "Allow"} default button "Allow" with title "Pocket XR" giving up after 60' % json.dumps(question)
            r = subprocess.run(["osascript", "-e", script], capture_output=True, text=True, timeout=70)
            return "Allow" in r.stdout
        if shutil.which("zenity"):
            return subprocess.run(["zenity", "--question", "--title=Pocket XR", "--text=" + question, "--timeout=60"], timeout=70).returncode == 0
        if shutil.which("kdialog"):
            return subprocess.run(["kdialog", "--title", "Pocket XR", "--yesno", question], timeout=70).returncode == 0
    except (OSError, subprocess.SubprocessError) as e:
        log("ask: %s" % e)
    log("no dialog tool: pairing refused")
    return False


def pick_pairing(pairings, phone_address):
    """The waiting pairing to give the PIN to: the one from the asking phone's address, else the only one waiting."""
    if not isinstance(pairings, list):
        return None
    mine = [p for p in pairings if isinstance(p, dict) and p.get("address") == phone_address and p.get("id")]
    if mine:
        return mine[-1]["id"]
    ids = [p.get("id") for p in pairings if isinstance(p, dict) and p.get("id")]
    return ids[0] if len(ids) == 1 else None


def sunshine_pin(pin, name, port, phone_address=None):
    """Types [pin] into Sunshine's web API on [port] + 1 (Basic sign-in with the saved login).

    Newer Sunshine (seen in 2026.914) lists the phones waiting to pair at GET /api/pin
    ({"pairings":[{"address","id","name"}]}) and wants {"pairing_id","pin","name"}; without pairing_id it answers 400.
    Older Sunshine takes {"pin","name"} alone. The phone starts pairing a few seconds after its user taps Allow, so
    this waits up to about 40 s for it to show up."""
    try:
        with open(LOGIN, encoding="utf-8") as f:
            login = json.load(f)
    except (OSError, ValueError):
        return {"ok": False, "why": "no Sunshine login saved: run pocketxr-pc-screens.sh"}
    if not pin:
        return {"ok": False, "why": "no PIN"}
    auth = base64.b64encode(("%s:%s" % (login["username"], login["password"])).encode()).decode()
    # Sunshine's own self-signed certificate, on this computer's own address only.
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    url = "https://localhost:%d/api/pin" % (port + 1)

    def call(method, body=None):
        req = urllib.request.Request(url, data=None if body is None else json.dumps(body).encode(), method=method,
                                     headers={"Authorization": "Basic " + auth, "Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, context=ctx, timeout=5) as r:
                return r.status, json.loads(r.read().decode() or "{}")
        except urllib.error.HTTPError as e:
            try:  # the body may be JSON, HTML or nothing at all
                data = json.loads(e.read().decode() or "{}")
                return e.code, data if isinstance(data, dict) else {}
            except Exception:
                return e.code, {}

    def clear_earlier(phone_name):
        # Sunshine 2026.914 adds a record each time a phone pairs, even with a certificate it already has, and lets a
        # certificate in only when exactly one record matches it: a phone paired again was refused with "Client
        # certificate identity is not enabled". So the phone's earlier records (the name given here) go first.
        req = urllib.request.Request(url.replace("/api/pin", "/api/clients/list"), headers={"Authorization": "Basic " + auth})
        try:
            with urllib.request.urlopen(req, context=ctx, timeout=5) as r:
                clients = json.loads(r.read().decode() or "{}").get("named_certs", [])
        except Exception as e:
            log("clients: %s" % e)
            return
        for c in clients:
            if isinstance(c, dict) and c.get("name") == phone_name and c.get("uuid"):
                body = json.dumps({"uuid": c["uuid"]}).encode()
                req = urllib.request.Request(url.replace("/api/pin", "/api/clients/unpair"), data=body, method="POST",
                                             headers={"Authorization": "Basic " + auth, "Content-Type": "application/json"})
                try:
                    with urllib.request.urlopen(req, context=ctx, timeout=5) as r:
                        log("earlier pairing of %s (%s) removed: %s" % (phone_name, c["uuid"], r.read().decode()))
                except Exception as e:
                    log("unpair: %s" % e)

    last = ""
    cleared = False
    for _ in range(40):
        try:
            code, listed = call("GET")
            if code == 200 and isinstance(listed, dict) and "pairings" in listed:
                pairing = pick_pairing(listed["pairings"], phone_address)
                if pairing is None:
                    last = "no phone waiting to pair yet (%d waiting)" % len(listed["pairings"] or [])
                    time.sleep(1)
                    continue
                if not cleared:
                    cleared = True
                    clear_earlier(name)
                code, answer = call("POST", {"pairing_id": pairing, "pin": pin, "name": name})
            else:  # an older Sunshine, without the list
                code, answer = call("POST", {"pin": pin, "name": name})
            if answer.get("status") in (True, "true"):
                log("PIN typed for %s on port %d" % (name, port))
                return {"ok": True}
            last = "HTTP %d %s" % (code, answer.get("error", ""))
        except Exception as e:  # Sunshine is starting, or not there
            last = str(e)
        time.sleep(1)
    log("pin: %s" % last)
    return {"ok": False, "why": "Sunshine did not take the PIN (%s)" % last}


def screens_info():
    try:
        with open(SCREENS, encoding="utf-8") as f:
            info = json.load(f)
        return info if isinstance(info, dict) else {}
    except (OSError, ValueError):
        return {}


def screens():
    """The Sunshine ports, one per PC screen, from the setup; just the usual one when it wrote none."""
    try:
        ports = [int(p) for p in screens_info().get("ports", [])]
    except (ValueError, TypeError):
        ports = []
    return ports or [BASE_PORT]


def state_file(port):
    """PC screen N's Sunshine keeps its paired phones here (the setup's sunshine-N/sunshine.conf)."""
    return os.path.join(CONFIG_DIR, "sunshine-%d" % ((port - BASE_PORT) // 1000 + 1), "sunshine_state.json")


def read_state(path):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def share_pairing(port, name):
    """Copies the phone [name] just paired with the Sunshine on [port] to the other PC screens' Sunshines.

    Sunshine has no web call that adds a phone's certificate, so each other Sunshine is stopped, the phone's record is
    written into its state file (its earlier records of this phone or certificate first removed: Sunshine 2026.914 lets
    a certificate in only when exactly one record matches it) and started again. Sunshine saves the pairing when the
    phone finishes it, a few seconds after the PIN, so this waits for it (up to 60 s). Runs on its own thread."""
    others = [p for p in screens() if p != port]
    if not others:
        return
    record = None
    for _ in range(60):
        devices = read_state(state_file(port)).get("root", {}).get("named_devices", [])
        mine = [d for d in devices if isinstance(d, dict) and d.get("name") == name and d.get("cert")]
        if mine:
            record = mine[-1]
            break
        time.sleep(1)
    if record is None:
        log("share: %s's pairing on port %d not saved within 60 s; not copied" % (name, port))
        return
    for other in others:
        path = state_file(other)
        state = read_state(path)
        root = state.setdefault("root", {})
        devices = [d for d in root.get("named_devices", []) if isinstance(d, dict)]
        if any(d.get("cert") == record["cert"] and d.get("name") == name for d in devices) and                 sum(d.get("cert") == record["cert"] for d in devices) == 1:
            continue  # already there
        n = (other - BASE_PORT) // 1000 + 1
        unit = "pocketxr-sunshine@%d.service" % n
        subprocess.run(["systemctl", "--user", "stop", unit], capture_output=True, timeout=30)
        state = read_state(path)  # as Sunshine left it
        root = state.setdefault("root", {})
        root.setdefault("uniqueid", str(__import__("uuid").uuid4()).upper())
        devices = [d for d in root.get("named_devices", []) if isinstance(d, dict)
                   and d.get("name") != name and d.get("cert") != record["cert"]]
        devices.append(dict(record))
        root["named_devices"] = devices
        try:
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "w", encoding="utf-8") as f:
                json.dump(state, f, indent=4)
            log("share: %s's pairing copied to PC screen %d (port %d)" % (name, n, other))
        except OSError as e:
            log("share: %s" % e)
        subprocess.run(["systemctl", "--user", "start", unit], capture_output=True, timeout=30)


VIRTUAL_PREFIX = "Virtual-sunshine-"  # the patched Sunshine's KWin output for the stream on its port
_arrange_until = [0.0]


def arrange_virtual_outputs():
    """Keeps the PC screens' virtual outputs side by side, right of the computer's own screens, in port order.

    KWin remembers where outputs were for each set of outputs (~/.config/kwinoutputconfig.json) and puts them back
    there. Each Sunshine's encoder check makes its output alone at the first free place, right of the panel, so KWin
    then put PC screens 1 and 2 at the same place when both streamed (the Deck, 20 Nov 2026: both at 949,0, and PC
    screen 2 showed PC screen 1's picture). Moving them apart once is remembered too. Returns what it moved."""
    try:
        r = subprocess.run(["kscreen-doctor", "-j"], capture_output=True, text=True, timeout=10)
        outputs = json.loads(r.stdout).get("outputs", [])
    except (OSError, ValueError, subprocess.SubprocessError):
        return []

    def logical(o):
        scale = float(o.get("scale") or 1)
        # rounded up, as KWin does (the Deck's panel: 1280x800 at 1.35 is 949x593)
        return -(-o["size"]["width"] * 100 // int(round(scale * 100))), -(-o["size"]["height"] * 100 // int(round(scale * 100)))

    live = [o for o in outputs if o.get("enabled") and o.get("pos") and o.get("size")]
    virtual = sorted((o for o in live if str(o.get("name", "")).startswith(VIRTUAL_PREFIX)),
                     key=lambda o: str(o["name"]))
    if not virtual:
        return []
    real = [o for o in live if o not in virtual]
    x = max((o["pos"]["x"] + logical(o)[0] for o in real), default=0)
    moves = []
    for o in virtual:
        if (o["pos"]["x"], o["pos"]["y"]) != (x, 0):
            moves.append("output.%s.position.%d,0" % (o["name"], x))
        x += logical(o)[0]
    if moves:
        try:
            subprocess.run(["kscreen-doctor"] + moves, capture_output=True, timeout=10)
            log("outputs: " + " ".join(moves))
        except (OSError, subprocess.SubprocessError) as e:
            log("outputs: %s" % e)
    return moves


def watch_outputs():
    """Every 2 s for a minute after a phone asks for a PC screen (screen-prepare), every 10 s otherwise."""
    if not shutil.which("kscreen-doctor"):
        return
    while True:
        if screens_info().get("virtual"):
            arrange_virtual_outputs()
        time.sleep(2 if time.time() < _arrange_until[0] else 10)


# PC VR on Linux: Pocket XR's own ALVR streamer, the version its client speaks (as the Windows helper bundles it).
ALVR_VERSION = "21.0.0-dev14"
ALVR_URL = os.environ.get("POCKETXR_ALVR_URL") or (  # the override is for tests
    "https://github.com/alvr-org/ALVR-nightly/releases/download/v21.0.0-dev14%2Bnightly.2026.11.04/alvr_streamer_linux.tar.gz")
ALVR_SHA256 = os.environ.get("POCKETXR_ALVR_SHA256") or "a262c1dea4f75b29b004b9699e90898785cecc7b29ac03c521ab3e7023715c16"
ALVR_HOME = os.path.expanduser("~/.local/share/pocketxr/alvr")
ALVR_ROOT = os.path.join(ALVR_HOME, "alvr_streamer_linux")
ALVR_DRIVER = os.path.join(ALVR_ROOT, "lib64", "alvr")  # what SteamVR loads (driver.vrdrivermanifest)
ALVR_DASHBOARD = os.path.join(ALVR_ROOT, "bin", "alvr_dashboard")
ALVR_SESSION = os.path.join(os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config"), "alvr", "session.json")
OPENVR_PATHS = os.path.join(os.environ.get("XDG_CONFIG_HOME") or os.path.expanduser("~/.config"), "openvr", "openvrpaths.vrpath")
_vr = {"started_at": 0.0, "installing": False, "install_error": None, "ready_for": set()}


def steam_root():
    """Steam's own folder (the native Steam client; the Steam Deck's too). None when Steam isn't installed."""
    for d in ("~/.steam/steam", "~/.local/share/Steam", "~/.steam/debian-installation"):
        d = os.path.realpath(os.path.expanduser(d))
        if os.path.isdir(os.path.join(d, "steamapps")):
            return d
    return None


def alvr_installed():
    return os.path.isfile(os.path.join(ALVR_DRIVER, "driver.vrdrivermanifest"))


def install_alvr():
    """Downloads ALVR's Linux streamer (about 80 MB), checks it, and unpacks it to ALVR_HOME. On its own thread."""
    import hashlib
    import tarfile
    import tempfile
    try:
        os.makedirs(ALVR_HOME, exist_ok=True)
        with tempfile.NamedTemporaryFile(dir=ALVR_HOME, suffix=".tar.gz", delete=False) as tmp:
            log("ALVR: downloading the %s streamer" % ALVR_VERSION)
            digest = hashlib.sha256()
            with urllib.request.urlopen(ALVR_URL, timeout=60) as r:
                while True:
                    chunk = r.read(1 << 20)
                    if not chunk:
                        break
                    digest.update(chunk)
                    tmp.write(chunk)
        if digest.hexdigest() != ALVR_SHA256:
            raise ValueError("the download is not the ALVR it should be (SHA-256 %s)" % digest.hexdigest())
        staging = tempfile.mkdtemp(dir=ALVR_HOME)
        with tarfile.open(tmp.name) as tar:
            if hasattr(tarfile, "data_filter"):
                tar.extractall(staging, filter="data")
            else:
                for m in tar.getmembers():
                    if m.name.startswith("/") or ".." in m.name.split("/"):
                        raise ValueError("unsafe path in the archive: " + m.name)
                tar.extractall(staging)
        if os.path.isdir(ALVR_ROOT):
            shutil.rmtree(ALVR_ROOT)
        os.rename(os.path.join(staging, "alvr_streamer_linux"), ALVR_ROOT)
        shutil.rmtree(staging, ignore_errors=True)
        os.unlink(tmp.name)
        log("ALVR: streamer %s installed to %s" % (ALVR_VERSION, ALVR_ROOT))
        _vr["install_error"] = None
    except Exception as e:
        _vr["install_error"] = str(e)
        log("ALVR install: %s" % e)
        try:
            os.unlink(tmp.name)
        except Exception:
            pass
    finally:
        _vr["installing"] = False


def start_alvr_install():
    with _lock:
        if _vr["installing"] or alvr_installed():
            return
        _vr["installing"] = True
    threading.Thread(target=install_alvr, daemon=True).start()


def read_json(path):
    try:
        with open(path, encoding="utf-8-sig") as f:
            return json.load(f)
    except (OSError, ValueError):
        return None


def write_json(path, data, backup=True):
    if backup and os.path.isfile(path):
        shutil.copyfile(path, path + ".before-pocketxr")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, indent=2)


def alvr_dirs():
    """Every SteamVR driver folder named alvr_server in openvrpaths.vrpath."""
    found = []
    for d in (read_json(OPENVR_PATHS) or {}).get("external_drivers") or []:
        try:
            with open(os.path.join(d, "driver.vrdrivermanifest"), encoding="utf-8") as f:
                if "alvr_server" in f.read():
                    found.append(d)
        except (OSError, TypeError):
            pass
    return found


def alvr_matches():
    """The ALVR SteamVR would load is the version Pocket XR speaks: ours, or one whose settings say so."""
    dirs = alvr_dirs()
    if dirs and os.path.realpath(dirs[0]) == os.path.realpath(ALVR_DRIVER):
        return True
    return bool(dirs) and str((read_json(ALVR_SESSION) or {}).get("server_version", "")).startswith(ALVR_VERSION)


def use_our_alvr():
    """With SteamVR closed: ours registered with SteamVR, any other ALVR taken out (one ALVR at a time, or their ports
    clash). Writes openvrpaths.vrpath itself; SteamVR writes that file when it first runs. True when it changed."""
    if not alvr_installed():
        return False
    paths = read_json(OPENVR_PATHS)
    if paths is None:
        log("ALVR: SteamVR has not run on this computer yet (no openvrpaths.vrpath)")
        return False
    others = alvr_dirs()
    drivers = [d for d in (paths.get("external_drivers") or []) if d not in others]
    if others == [ALVR_DRIVER]:
        return False
    paths["external_drivers"] = drivers + [ALVR_DRIVER]
    write_json(OPENVR_PATHS, paths)
    log("ALVR: registered Pocket XR's %s with SteamVR%s" % (ALVR_VERSION, " in place of " + ", ".join(others) if others else ""))
    return True


def unblock_alvr():
    """SteamVR blocks a driver after it crashed a few times ("safe mode"), then finds no headset: lifted here."""
    root = steam_root()
    path = root and os.path.join(root, "config", "steamvr.vrsettings")
    data = read_json(path) if path else None
    driver = (data or {}).get("driver_alvr_server")
    if not isinstance(driver, dict) or "blocked_by_safe_mode" not in driver:
        return
    del driver["blocked_by_safe_mode"]
    if not driver:
        del data["driver_alvr_server"]
    write_json(path, data)
    log("SteamVR had blocked ALVR (safe mode): unblocked")


def steamvr_running():
    return subprocess.run(["pgrep", "-x", "vrserver"], capture_output=True).returncode == 0


def alvr_api(method, path, body=None):
    """ALVR's own web API on this computer, while SteamVR runs. None if it doesn't answer."""
    req = urllib.request.Request("http://127.0.0.1:8082" + path, method=method,
                                 data=json.dumps(body).encode() if method == "POST" else None,  # null when empty
                                 headers={"X-ALVR": "true", "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=1.5) as r:
            return r.read().decode()
    except Exception:
        return None


def steamvr_state():
    if _vr["installing"]:
        return "starting"
    if not steamvr_running():
        return "starting" if time.time() - _vr["started_at"] < 30 else "off"
    return "ready" if alvr_api("GET", "/api/version") is not None else "starting"


def launch(argv):
    """Starts a program outside this service, so it keeps running when the helper restarts."""
    if shutil.which("systemd-run"):
        argv = ["systemd-run", "--user", "--collect", "--quiet"] + argv
    try:
        subprocess.Popen(argv, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                         start_new_session=True)
    except OSError as e:
        log("launch %s: %s" % (argv[-1], e))


def start_alvr_dashboard():
    """ALVR's dashboard restarts SteamVR when a setting needs it; it only has to be running."""
    if not os.path.isfile(ALVR_DASHBOARD):
        return
    if subprocess.run(["pgrep", "-f", ALVR_DASHBOARD], capture_output=True).returncode == 0:
        return
    log("starting ALVR's dashboard")
    launch([ALVR_DASHBOARD])


def start_steamvr():
    if steamvr_running() or time.time() - _vr["started_at"] < 30:
        return
    _vr["started_at"] = time.time()
    use_our_alvr()
    unblock_alvr()
    start_alvr_dashboard()
    log("starting SteamVR for the phone")
    launch(["steam", "steam://rungameid/250820"] if shutil.which("steam") else ["xdg-open", "steam://rungameid/250820"])


# What the glasses need from ALVR, as on Windows: the view sized by the phone, 60 frames a second, ALVR's own hand
# gestures off (Pocket XR sends the pinch), and constant bitrate with filler data (on Windows, AMD's encoder sent
# near-empty frames after a still picture and the glasses froze on the last one; 5 December 2026).
VIDEO_VALUES = [
    (("video", "transcoding_view_resolution", "variant"), "Scale"),
    (("video", "transcoding_view_resolution", "Scale"), 1.0),
    (("video", "emulated_headset_view_resolution", "variant"), "Scale"),
    (("video", "emulated_headset_view_resolution", "Scale"), 1.0),
    (("video", "preferred_fps"), 60.0),
    (("video", "encoder_config", "rate_control_mode", "variant"), "Cbr"),
    (("video", "encoder_config", "filler_data"), True),
    (("headset", "controllers", "content", "hand_tracking_interaction", "enabled"), False),
]


def _get(d, path):
    for k in path:
        d = d[k]
    return d


def _set(d, path, value):
    for k in path[:-1]:
        d = d[k]
    d[path[-1]] = value


def _same(a, b):
    if isinstance(b, float):
        return isinstance(a, (int, float)) and not isinstance(a, bool) and abs(a - b) < 1e-6
    return a == b


def settings_wrong(settings):
    """The (path, value) pairs ALVR's settings don't have yet."""
    wrong = []
    for path, value in VIDEO_VALUES:
        try:
            if _same(_get(settings, path), value):
                continue
        except (KeyError, TypeError):
            pass
        wrong.append((path, value))
    return wrong


def prepare_alvr(phone_alvr_name):
    """Trusts the phone in ALVR and sets what the glasses need. True if a setting changed that needs SteamVR restarted."""
    if steamvr_running():
        # ALVR keeps its file up to date while it runs; changes go through its API.
        session = read_json(ALVR_SESSION)
        if session is None or alvr_api("GET", "/api/version") is None:
            return False
        if phone_alvr_name and phone_alvr_name not in _vr["ready_for"]:
            alvr_api("POST", "/api/session/client-connections",
                     [phone_alvr_name, {"AddIfMissing": {"trusted": True, "manual_ips": []}}])
            alvr_api("POST", "/api/session/client-connections", [phone_alvr_name, "Trust"])
            alvr_api("POST", "/api/session/client-connections", [phone_alvr_name, {"SetDisplayName": "Pocket XR"}])
            log("ALVR: trusted %s over its API" % phone_alvr_name)
            _vr["ready_for"].add(phone_alvr_name)
        wrong = settings_wrong(session.get("session_settings", {}))
        if not wrong:
            return False
        log("ALVR: setting the glasses' view and frame rate over its API")
        alvr_api("POST", "/api/session/values", [
            {"path": [{"Name": "session_settings"}] + [{"Name": k} for k in path], "value": value} for path, value in wrong])
        return True
    session = read_json(ALVR_SESSION)
    if session is None:
        return False  # ALVR makes its settings when it first runs; they are set over its API then
    changed = False
    try:
        for path, value in settings_wrong(session["session_settings"]):
            _set(session["session_settings"], path, value)
            changed = True
    except (KeyError, TypeError) as e:
        log("ALVR settings: %s" % e)
    if phone_alvr_name:
        conns = session.get("client_connections") or {}
        entry = conns.get(phone_alvr_name)
        if not (isinstance(entry, dict) and entry.get("trusted") is True):
            conns[phone_alvr_name] = {"display_name": "Pocket XR", "current_ip": None, "manual_ips": [],
                                      "trusted": True, "connection_state": "Disconnected"}
            session["client_connections"] = conns
            changed = True
    if changed:
        write_json(ALVR_SESSION, session)
        log("ALVR: trusted the phone and set the glasses' view in its settings file")
    return False


def pc_vr(op, phone_alvr_name):
    """status and start on Linux: what the phone's PC VR tile shows, and getting the computer ready."""
    steam = steam_root() is not None
    if op == "idr":
        alvr_api("POST", "/api/insert-idr")
        return {"ok": True}
    if op == "start" and steam and not alvr_installed() and not alvr_matches():
        start_alvr_install()  # the phone shows "starting" until it is in and SteamVR runs
    alvr = alvr_installed() or alvr_matches() or _vr["installing"]
    if steam and alvr and not _vr["installing"]:
        if op == "start":
            if not steamvr_running():
                use_our_alvr()
            if prepare_alvr(phone_alvr_name):
                log("ALVR's view changed: its dashboard restarts SteamVR")
                _vr["started_at"] = time.time()
                start_alvr_dashboard()
                alvr_api("POST", "/api/steamvr/restart")
            start_steamvr()
        elif steamvr_running():
            start_alvr_dashboard()
            prepare_alvr(phone_alvr_name)
    elif op == "start" and steam and _vr["install_error"]:
        log("PC VR: ALVR is not installed (%s)" % _vr["install_error"])
    return {"steam": steam, "alvr": alvr, "steamvr": steamvr_state() if steam and alvr else "off"}


def answer(request, phone_address=None):
    op = request.get("op")
    if op == "pair":
        phone = request.get("phone") or "A phone"
        what = "PC screens" if platform.system() == "Darwin" else "PC screens and PC VR"
        if not ask("%s wants to use this computer with Pocket XR (%s).\n\nAllow it?" % (phone, what)):
            return {"ok": False, "why": "not allowed on the PC"}
        log("paired " + phone)
        return {"ok": True, "token": add_phone(phone), "pc": NAME}
    if not known(request.get("token")):
        return {"ok": False, "why": "not paired"}
    if op == "apollo-pin":
        port = int(request.get("port") or BASE_PORT)
        name = request.get("name") or "Pocket XR"
        result = sunshine_pin(request.get("pin"), name, port, phone_address)
        if result.get("ok") and len(screens()) > 1:
            threading.Thread(target=share_pairing, args=(port, name), daemon=True).start()
        return result
    if op == "screen-prepare":
        # The phone asks just before it streams (the Mac helper sizes its virtual screen here). On Linux each Sunshine
        # makes its own virtual output at the stream's size when the stream starts; the output watcher then keeps the
        # outputs apart, checking often for the next minute.
        _arrange_until[0] = time.time() + 60
        return {"ok": True}
    if op == "screens-setup":
        return {"ok": False, "why": "on Linux and macOS, run pocketxr-pc-screens.sh on the computer"}
    if op in ("status", "start"):
        # "os": a Linux computer gets relative mouse moves from the phone (SteamOS mapped positions against the Deck's
        # unrotated panel, so the cursor stopped partway down). "linux-virtual": each PC screen is its own virtual
        # output at scale 1, where Sunshine maps positions right, so the phone sends positions: with relative moves the
        # one cursor would wander from one PC screen's output into another's.
        if platform.system() == "Darwin":
            os_name = "mac"
        else:
            os_name = "linux-virtual" if screens_info().get("virtual") else "linux"
        # "virtual": each PC screen is a virtual screen made at the stream's size, so the phone asks for the window's shape
        vr = {"steam": False, "alvr": False, "steamvr": "off"} if os_name == "mac" else pc_vr(op, request.get("alvr"))
        return dict({"ok": True, "pc": NAME, "os": os_name, "virtual": os_name == "linux-virtual"}, **vr)
    if op == "idr" and platform.system() == "Linux":
        return pc_vr(op, None)
    return {"ok": False, "why": "unknown request"}


def serve_tcp():
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("0.0.0.0", PORT))
    srv.listen(8)
    while True:
        conn, peer = srv.accept()
        threading.Thread(target=client, args=(conn, peer[0]), daemon=True).start()


def client(conn, phone_address):
    with conn:
        try:
            conn.settimeout(130)
            reader = conn.makefile("r", encoding="utf-8")
            request = json.loads(reader.readline() or "{}")
            if request.get("op") == "hello":
                reply = signed(conn, reader, phone_address)
            elif uses_v2(request.get("token")):
                # A phone that has signed before never sends its bare token, so this is someone else's copy.
                log("tcp: a bare token from a phone that uses v2: refused")
                reply = {"ok": False, "why": "update Pocket XR"}
            else:
                reply = answer(request, phone_address)
            conn.sendall((json.dumps(reply) + "\n").encode())
        except Exception as e:
            log("tcp: %s" % e)


def signed(conn, reader, phone_address):
    """Protocol v2: a nonce out, then one signed request in."""
    not_paired = {"ok": False, "why": "not paired"}
    nonce = secrets.token_hex(16)
    conn.sendall((json.dumps({"ok": True, "v": 2, "nonce": nonce}) + "\n").encode())
    env = json.loads(reader.readline() or "{}")
    body, auth = env.get("body"), env.get("auth")
    token = token_by_id(env.get("id"))
    if not token or not isinstance(body, str) or not isinstance(auth, str) or \
            not hmac.compare_digest(sign(token, nonce, body), auth.lower()):
        log("tcp: a v2 request that does not check out: refused")
        return not_paired
    request = json.loads(body)
    if not isinstance(request, dict):
        return not_paired
    mark_v2(token)
    request["token"] = token
    return answer(request, phone_address)


def serve_udp():
    udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    udp.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    udp.bind(("0.0.0.0", PORT))
    while True:
        data, sender = udp.recvfrom(256)
        if data.startswith(b"POCKETXR-FIND"):
            udp.sendto(("POCKETXR-HERE 1 %d %s %s" % (PORT, NAME, ",".join(str(p) for p in screens()))).encode(), sender)


def main():
    log("started on %s (%s)" % (NAME, platform.system()))
    threading.Thread(target=serve_udp, daemon=True).start()
    if platform.system() == "Linux":
        threading.Thread(target=watch_outputs, daemon=True).start()
    serve_tcp()


if __name__ == "__main__":
    if "--answer" in sys.argv:  # for tests: one request on stdin, the answer on stdout
        print(json.dumps(answer(json.loads(sys.stdin.read()))))
    else:
        main()
