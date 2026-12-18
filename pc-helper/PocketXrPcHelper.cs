// Pocket XR PC helper (private; docs/PCVR-PLAN.md step 6).
//
// A small tray program on the gaming PC. Pocket XR's PC VR tile finds it on the local network and asks it to get the PC
// ready and start SteamVR, so nobody has to touch the PC:
//   - checks that Steam, SteamVR and ALVR's streamer are installed, and says what is missing;
//   - trusts the phone in ALVR and sets the view and frame rate the glasses need;
//   - starts SteamVR, and tells the phone when it is ready.
//
// Protocol (port 47610, UDP and TCP, local network only):
//   UDP  phone broadcasts "POCKETXR-FIND 1"; the helper answers "POCKETXR-HERE 1 <tcp port> <PC name>".
//   TCP  one JSON line in, one JSON line out:
//        {"op":"pair","phone":"<name>"}                    asks the PC's user; {"ok":true,"token":"..."} or {"ok":false,...}
//        {"op":"status"|"start","token":"...","alvr":"<the phone's ALVR name>"}
//            {"ok":true,"pc":"...","steam":bool,"alvr":bool,"steamvr":"off|starting|ready"}; start also gets the PC ready
//        {"op":"idr","token":"..."}                        asks the streamer for a fresh full frame
//        {"op":"apollo-pin","token":"...","pin":"1234","name":"...","port":47989}
//            PC screens: types the phone's pairing PIN into Apollo for the user and gives the phone the permissions a PC
//            screen needs (launch, mouse, keyboard); with "virtual":true (Moonlight on Linux and macOS, which cannot ask for
//            one) also Apollo's "always use virtual display"; {"ok":true} or {"ok":false,"why":"..."}
//        {"op":"screens-setup","token":"...","phone":"..."}  asks the PC's user, then runs the PC screens setup
// Protocol v2 (Dec 2026): the token never crosses the network after pairing. The phone sends {"op":"hello","v":2}; the
// helper answers {"ok":true,"v":2,"nonce":"<hex>"} and reads one more line on the same connection:
//   {"v":2,"id":"<SHA-256 hex of the token>","body":"<the request above, as a JSON string, without token>",
//    "auth":"<HMAC-SHA256 hex, key = the token, over nonce + "\n" + body>"}
// and answers the body as if it carried the token. Once a phone has used v2, its token alone (v1) is refused. Old phones
// still use v1. See pc-helper/PROTOCOL-V2.md.
// A phone is allowed once on the PC (pair); its token is enough after that. Tokens live in
// %APPDATA%\PocketXR\pc-helper.json; "Forget phones" in the tray menu clears them.
//
// Installs itself: run from anywhere, it copies itself to %LOCALAPPDATA%\PocketXR\PcHelper, starts with Windows and adds
// itself to the Start menu (so Windows search finds it). Opened again while it runs, it shows a tray balloon.
//
// PC screens: the PC screens setup (pc-screens\PocketXR-PC-Screens.ps1) is built in, run from the tray menu or when a
// phone asks; it saves Apollo's web login for this helper (DPAPI, this Windows user only), so the helper can type
// pairing PINs into Apollo.
//
// Sound: while a PC screen streams, Apollo makes Steam Streaming Speakers the PC's sound device and should put the PC's own
// back after. With several PC screens the second Apollo took the first one's Steam Streaming Speakers for the PC's own and
// put those back (Mike's PC, 19 Nov 2026). So the helper keeps the PC's own device itself ([SoundKeeper]).
//
// Build (Windows' own compiler, nothing to install):
//   csc /target:winexe /win32icon:pocketxr.ico /r:System.Web.Extensions.dll /r:System.Windows.Forms.dll
//       /r:System.Drawing.dll /r:System.Security.dll /resource:pc-screens\PocketXR-PC-Screens.ps1,PcScreens.ps1
//       /out:PocketXrPcHelper.exe PocketXrPcHelper.cs

using System;
using System.Collections;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Threading;
using System.Web.Script.Serialization;
using System.Windows.Forms;
using Microsoft.Win32;

namespace PocketXr
{
    static class Program
    {
        [STAThread]
        static void Main(string[] args)
        {
            // A build check (protocol v2's hashes against the phone's test vector): exit code 0 when they match.
            if (args.Contains("--selfcheck")) { Environment.ExitCode = Crypto.SelfCheck() ? 0 : 1; return; }
            // A fresh install first (no lock held, so the installed copy it starts can take it), then one helper at a time.
            if (Install.Here(args)) return;
            bool created = false;
            Mutex mutex = null;
            // The copy that just installed this one may still be closing: wait for it a moment. Opened any other way (the
            // Start menu, a double-click) while a helper already runs, this copy asks that one to say where it is, and ends.
            int tries = args.Contains("--installed") ? 50 : 1;
            for (int i = 0; i < tries && !created; i++)
            {
                if (mutex != null) mutex.Dispose();
                mutex = new Mutex(true, "Global\\PocketXrPcHelper", out created);
                if (!created && i + 1 < tries) Thread.Sleep(100);
            }
            using (mutex)
            {
                if (!created) { AlreadyRunning.Tell(); return; }
                Install.AddToStartMenu();
                // Installed just now: it starts with Windows from here on (the menu can turn that off).
                if (args.Contains("--installed")) Install.SetStartWithWindows(true);
                Log.Line("started from " + Application.ExecutablePath + (Install.StartsWithWindows ? ", starts with Windows" : ""));
                Log.Line("protocol v2 self check: " + (Crypto.SelfCheck() ? "ok" : "FAILED"));
                Application.EnableVisualStyles();
                Application.Run(new Tray());
            }
        }
    }

    /// <summary>A second copy, opened while a helper runs, asks the running one to show where it is (a tray balloon).</summary>
    static class AlreadyRunning
    {
        const string EventName = "Local\\PocketXrPcHelperShow";

        public static void Tell()
        {
            try { using (var e = EventWaitHandle.OpenExisting(EventName)) e.Set(); }
            catch (Exception e) { Log.Line("already running, could not tell it: " + e.Message); }
        }

        /** Runs show on the tray's own thread each time another copy is opened. */
        public static void Listen(SynchronizationContext ui, Action show)
        {
            var signal = new EventWaitHandle(false, EventResetMode.AutoReset, EventName);
            new Thread(() => { while (signal.WaitOne()) ui.Post(_ => show(), null); }) { IsBackground = true, Name = "show" }.Start();
        }
    }

    /// <summary>Copies the helper to its own folder and starts it with Windows. True when the copy took over.</summary>
    static class Install
    {
        public static readonly string Dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "PocketXR", "PcHelper");
        public static readonly string Exe = Path.Combine(Dir, "PocketXrPcHelper.exe");
        const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
        const string RunName = "Pocket XR PC helper";

        public static bool Here(string[] args)
        {
            string self = Application.ExecutablePath;
            if (string.Equals(Path.GetFullPath(self), Path.GetFullPath(Exe), StringComparison.OrdinalIgnoreCase)) return false;
            try
            {
                // An installed copy already running is closed first, so it can be replaced.
                foreach (var p in Process.GetProcessesByName("PocketXrPcHelper"))
                {
                    if (p.Id == Process.GetCurrentProcess().Id) continue;
                    try { p.Kill(); p.WaitForExit(3000); } catch { }
                }
                Directory.CreateDirectory(Dir);
                File.Copy(self, Exe, true);
                SetStartWithWindows(true);
                Log.Line("installed to " + Exe);
                // The ALVR streamer that matches Pocket XR, when it came in the same download.
                string bundled = Path.Combine(Path.GetDirectoryName(self), "alvr_streamer_windows");
                if (Directory.Exists(bundled)) Streamer.InstallFrom(bundled);
                Streamer.AllowThroughFirewall();
                // The PowerShell version's shortcut, from before.
                string oldLink = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Startup), "Pocket XR PC helper.lnk");
                if (File.Exists(oldLink)) File.Delete(oldLink);
                Process.Start(new ProcessStartInfo(Exe) { UseShellExecute = true, Arguments = "--installed" });
                return true;
            }
            catch (Exception e)
            {
                Log.Line("install: " + e.Message);
                return false;
            }
        }

        /** The Start menu entry, so Windows search finds the helper. Made when it is missing; left alone after that. */
        public static readonly string StartMenuLink = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Programs), RunName + ".lnk");

        public static void AddToStartMenu()
        {
            if (File.Exists(StartMenuLink)) return;
            object shell = null, link = null;
            try
            {
                var flags = System.Reflection.BindingFlags.InvokeMethod;
                var set = System.Reflection.BindingFlags.SetProperty;
                Type type = Type.GetTypeFromProgID("WScript.Shell");
                shell = Activator.CreateInstance(type);
                link = type.InvokeMember("CreateShortcut", flags, null, shell, new object[] { StartMenuLink });
                Type lt = link.GetType();
                lt.InvokeMember("TargetPath", set, null, link, new object[] { Exe });
                lt.InvokeMember("WorkingDirectory", set, null, link, new object[] { Dir });
                lt.InvokeMember("IconLocation", set, null, link, new object[] { Exe + ",0" });
                lt.InvokeMember("Description", set, null, link, new object[] { "Lets Pocket XR start SteamVR and PC screens from your phone" });
                lt.InvokeMember("Save", flags, null, link, null);
                Log.Line("added to the Start menu: " + StartMenuLink);
            }
            catch (Exception e) { Log.Line("start menu: " + e.Message); }
            finally
            {
                if (link != null) System.Runtime.InteropServices.Marshal.ReleaseComObject(link);
                if (shell != null) System.Runtime.InteropServices.Marshal.ReleaseComObject(shell);
            }
        }

        public static bool StartsWithWindows
        {
            get { using (var k = Registry.CurrentUser.OpenSubKey(RunKey)) return k != null && k.GetValue(RunName) != null; }
        }

        public static void SetStartWithWindows(bool on)
        {
            using (var k = Registry.CurrentUser.CreateSubKey(RunKey))
            {
                if (on) k.SetValue(RunName, "\"" + Exe + "\"");
                else if (k.GetValue(RunName) != null) k.DeleteValue(RunName);
            }
        }
    }

    /**
     * ALVR's streamer for Windows, the version Pocket XR's built-in client speaks (ALVR only connects to its own
     * version). It comes in the helper's download and is installed beside the helper, then registered with SteamVR in
     * place of any other ALVR. Its starting settings have ALVR's setup wizard and new-version popup off, and what the
     * glasses need on.
     */
    static class Streamer
    {
        /** The version Pocket XR's client was built for; another ALVR won't connect to it. */
        public const string Version = "21.0.0-dev14";
        public static readonly string Dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "PocketXR", "ALVR");
        static readonly JavaScriptSerializer Json = new JavaScriptSerializer { MaxJsonLength = int.MaxValue, RecursionLimit = 200 };

        public static bool Installed { get { return File.Exists(Path.Combine(Dir, "driver.vrdrivermanifest")); } }

        public static void InstallFrom(string source)
        {
            try
            {
                // Its own settings are kept when it's already there (trusted phones, anything the user changed).
                string session = Path.Combine(Dir, "session.json");
                string keep = File.Exists(session) ? File.ReadAllText(session) : null;
                CopyTree(source, Dir);
                if (keep != null) File.WriteAllText(session, keep);
                Log.Line("ALVR streamer " + Version + " installed to " + Dir);
            }
            catch (Exception e) { Log.Line("ALVR streamer install: " + e.Message); }
        }

        static void CopyTree(string from, string to)
        {
            Directory.CreateDirectory(to);
            foreach (var f in Directory.GetFiles(from)) File.Copy(f, Path.Combine(to, Path.GetFileName(f)), true);
            foreach (var d in Directory.GetDirectories(from)) CopyTree(d, Path.Combine(to, Path.GetFileName(d)));
        }

        /** The ALVR in [dir] is the version Pocket XR speaks: ours, or one whose settings say so. */
        public static bool Matches(string dir)
        {
            if (dir == null) return false;
            if (string.Equals(Path.GetFullPath(dir).TrimEnd('\\'), Path.GetFullPath(Dir).TrimEnd('\\'), StringComparison.OrdinalIgnoreCase)) return true;
            try
            {
                var root = (Dictionary<string, object>)Json.DeserializeObject(File.ReadAllText(Path.Combine(dir, "session.json")));
                object v;
                return root.TryGetValue("server_version", out v) && (v as string ?? "").StartsWith(Version);
            }
            catch { return false; }
        }

        /**
         * With SteamVR closed: when the registered ALVR isn't the version Pocket XR speaks and ours is installed, ours is
         * registered with SteamVR in its place (SteamVR's own vrpathreg). True when it changed.
         */
        public static bool UseOurs(string steamDir)
        {
            string registered = Pc.AlvrDir;
            if (Matches(registered) || !Installed) return false;
            string reg = Path.Combine(steamDir, "steamapps", "common", "SteamVR", "bin", "win64", "vrpathreg.exe");
            if (!File.Exists(reg)) { Log.Line("SteamVR's vrpathreg not found"); return false; }
            foreach (var other in Pc.AlvrDirs()) Run(reg, "removedriver \"" + other + "\"");
            Run(reg, "adddriver \"" + Dir + "\"");
            Log.Line("ALVR: " + (registered == null ? "none was set up" : "the one in " + registered + " is another version") + "; registered Pocket XR's " + Version);
            return true;
        }

        static void Run(string exe, string args)
        {
            var p = Process.Start(new ProcessStartInfo(exe, args) { UseShellExecute = false, CreateNoWindow = true });
            p.WaitForExit(15000);
        }

        /**
         * SteamVR's server receives the stream: Windows Firewall must let it in. ALVR's own setup adds these rules; on a
         * PC without them, they are added once, which asks the user to allow it (Windows' administrator prompt).
         */
        public static void AllowThroughFirewall()
        {
            try
            {
                var check = Process.Start(new ProcessStartInfo("netsh", "advfirewall firewall show rule name=\"SteamVR ALVR vrserver\"") { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true });
                check.StandardOutput.ReadToEnd();
                check.WaitForExit(10000);
                if (check.ExitCode == 0) return;
                string steam = Pc.SteamExe == null ? null : Path.GetDirectoryName(Pc.SteamExe);
                if (steam == null) return;
                string bin = Path.Combine(steam, "steamapps", "common", "SteamVR", "bin");
                string rules = "";
                foreach (var arch in new[] { "win64", "win32" })
                    rules += (rules.Length > 0 ? " & " : "") + "netsh advfirewall firewall add rule name=\"SteamVR ALVR vrserver\" dir=in action=allow program=\"" + Path.Combine(bin, arch, "vrserver.exe") + "\" enable=yes";
                Log.Line("asking to let SteamVR through Windows Firewall");
                var p = Process.Start(new ProcessStartInfo("cmd.exe", "/c " + rules) { UseShellExecute = true, Verb = "runas", WindowStyle = ProcessWindowStyle.Hidden });
                p.WaitForExit(60000);
            }
            catch (Exception e) { Log.Line("firewall: " + e.Message); }
        }
    }

    static class Log
    {
        static readonly string Dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "PocketXR");
        static readonly object Gate = new object();

        public static void Line(string text)
        {
            lock (Gate)
            {
                try
                {
                    Directory.CreateDirectory(Dir);
                    // Shared, so a second copy (an install starting the installed one) can't lock the other out.
                    using (var f = new FileStream(Path.Combine(Dir, "pc-helper.log"), FileMode.Append, FileAccess.Write, FileShare.ReadWrite))
                    using (var w = new StreamWriter(f)) w.WriteLine(DateTime.Now.ToString("HH:mm:ss ") + text);
                }
                catch { }
            }
        }
    }

    /// <summary>Steam, SteamVR and ALVR's streamer on this PC.</summary>
    static class Pc
    {
        static readonly JavaScriptSerializer Json = new JavaScriptSerializer { MaxJsonLength = int.MaxValue, RecursionLimit = 200 };
        static DateTime startedAt = DateTime.MinValue;
        static readonly HashSet<string> readyFor = new HashSet<string>();

        public static string SteamExe
        {
            get
            {
                using (var k = Registry.CurrentUser.OpenSubKey(@"Software\Valve\Steam"))
                {
                    var p = k == null ? null : k.GetValue("SteamExe") as string;
                    return p != null && File.Exists(p) ? p : null;
                }
            }
        }

        /// <summary>Every SteamVR driver folder named alvr_server in openvrpaths.vrpath.</summary>
        public static List<string> AlvrDirs()
        {
            var found = new List<string>();
            try
            {
                string paths = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "openvr", "openvrpaths.vrpath");
                if (!File.Exists(paths)) return found;
                var root = (Dictionary<string, object>)Json.DeserializeObject(File.ReadAllText(paths));
                object drivers;
                if (!root.TryGetValue("external_drivers", out drivers) || drivers == null) return found;
                foreach (var d in (IEnumerable)drivers)
                {
                    string dir = d as string;
                    if (dir == null) continue;
                    string manifest = Path.Combine(dir, "driver.vrdrivermanifest");
                    if (File.Exists(manifest) && File.ReadAllText(manifest).Contains("alvr_server")) found.Add(dir);
                }
            }
            catch (Exception e) { Log.Line("drivers: " + e.Message); }
            return found;
        }

        /// <summary>ALVR's streamer folder: the SteamVR driver named alvr_server in openvrpaths.vrpath.</summary>
        public static string AlvrDir
        {
            get
            {
                try
                {
                    string paths = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "openvr", "openvrpaths.vrpath");
                    if (!File.Exists(paths)) return null;
                    var root = (Dictionary<string, object>)Json.DeserializeObject(File.ReadAllText(paths));
                    object drivers;
                    if (!root.TryGetValue("external_drivers", out drivers) || drivers == null) return null;
                    foreach (var d in (IEnumerable)drivers)
                    {
                        string dir = d as string;
                        if (dir == null) continue;
                        string manifest = Path.Combine(dir, "driver.vrdrivermanifest");
                        if (File.Exists(manifest) && File.ReadAllText(manifest).Contains("alvr_server")) return dir;
                    }
                }
                catch (Exception e) { Log.Line("drivers: " + e.Message); }
                return null;
            }
        }

        public static bool SteamVrRunning { get { return Process.GetProcessesByName("vrserver").Length > 0; } }

        /// <summary>off: SteamVR isn't running. starting: it is, but ALVR doesn't answer yet. ready: ALVR answers.</summary>
        public static string SteamVrState
        {
            get
            {
                if (!SteamVrRunning) return (DateTime.Now - startedAt).TotalSeconds < 30 ? "starting" : "off";
                return Api("GET", "/api/version", null) != null ? "ready" : "starting";
            }
        }

        /// <summary>ALVR's own web API on this PC, while SteamVR runs. Null if it doesn't answer.</summary>
        public static string Api(string method, string path, string body)
        {
            try
            {
                var r = (HttpWebRequest)WebRequest.Create("http://127.0.0.1:8082" + path);
                r.Method = method;
                r.Timeout = 1500;
                r.Headers.Add("X-ALVR", "true");
                if (body != null)
                {
                    r.ContentType = "application/json";
                    var bytes = Encoding.UTF8.GetBytes(body);
                    using (var s = r.GetRequestStream()) s.Write(bytes, 0, bytes.Length);
                }
                using (var resp = (HttpWebResponse)r.GetResponse())
                using (var reader = new StreamReader(resp.GetResponseStream())) return reader.ReadToEnd();
            }
            catch { return null; }
        }

        /// <summary>
        /// What the glasses need from ALVR: the phone trusted, and the view sized by the phone (it asks for the glasses'
        /// own size, a little wider), at 60 frames a second. Returns true if a setting changed that only applies after
        /// SteamVR restarts.
        /// </summary>
        public static bool Prepare(string phoneAlvrName)
        {
            if (SteamVrRunning)
            {
                // ALVR's API takes changes but gives the session back empty (21.0.0-dev14): read its file, which it keeps
                // up to date while running.
                string dirNow = AlvrDir;
                string sessionFile = dirNow == null ? null : Path.Combine(dirNow, "session.json");
                if (sessionFile == null || !File.Exists(sessionFile) || Api("GET", "/api/version", null) == null) return false;
                string session = File.ReadAllText(sessionFile);
                if (!string.IsNullOrEmpty(phoneAlvrName) && !readyFor.Contains(phoneAlvrName))
                {
                    TrustOverApi(phoneAlvrName);
                    readyFor.Add(phoneAlvrName);
                }
                var root = (Dictionary<string, object>)Json.DeserializeObject(session);
                var settings = (Dictionary<string, object>)root["session_settings"];
                var video = (Dictionary<string, object>)settings["video"];
                if (HandGesturesOn(settings))
                {
                    Log.Line("ALVR: turning its own hand gestures off over its API (Pocket XR sends the pinch)");
                    Api("POST", "/api/session/values", Json.Serialize(new object[] {
                        PathValue(new object[] { "headset", "controllers", "content", "hand_tracking_interaction", "enabled" }, false),
                    }));
                }
                if (VideoIsRight(video)) return false;
                Log.Line("ALVR: setting the glasses' view and frame rate over its API");
                Api("POST", "/api/session/values", Json.Serialize(new object[] {
                    PathValue(new object[] { "video", "transcoding_view_resolution", "variant" }, "Scale"),
                    PathValue(new object[] { "video", "transcoding_view_resolution", "Scale" }, 1.0),
                    PathValue(new object[] { "video", "emulated_headset_view_resolution", "variant" }, "Scale"),
                    PathValue(new object[] { "video", "emulated_headset_view_resolution", "Scale" }, 1.0),
                    PathValue(new object[] { "video", "preferred_fps" }, 60.0),
                    PathValue(new object[] { "video", "encoder_config", "rate_control_mode", "variant" }, "Cbr"),
                    PathValue(new object[] { "video", "encoder_config", "filler_data" }, true),
                }));
                return true;
            }
            string dir = AlvrDir;
            if (dir == null) return false;
            string file = Path.Combine(dir, "session.json");
            if (!File.Exists(file)) return false;
            try
            {
                var root = (Dictionary<string, object>)Json.DeserializeObject(File.ReadAllText(file));
                bool changed = false;
                var settings = (Dictionary<string, object>)root["session_settings"];
                var video = (Dictionary<string, object>)settings["video"];
                if (HandGesturesOn(settings))
                {
                    HandGestures(settings)["enabled"] = false;
                    changed = true;
                }
                if (!VideoIsRight(video))
                {
                    foreach (var key in new[] { "transcoding_view_resolution", "emulated_headset_view_resolution" })
                    {
                        var res = (Dictionary<string, object>)video[key];
                        res["variant"] = "Scale";
                        res["Scale"] = 1.0;
                    }
                    video["preferred_fps"] = 60.0;
                    var encoder = (Dictionary<string, object>)video["encoder_config"];
                    ((Dictionary<string, object>)encoder["rate_control_mode"])["variant"] = "Cbr";
                    encoder["filler_data"] = true;
                    changed = true;
                }
                if (!string.IsNullOrEmpty(phoneAlvrName))
                {
                    object listObj;
                    root.TryGetValue("client_connections", out listObj);
                    var list = listObj as Dictionary<string, object> ?? new Dictionary<string, object>();
                    object entryObj;
                    var entry = list.TryGetValue(phoneAlvrName, out entryObj) ? (Dictionary<string, object>)entryObj : null;
                    if (entry == null || !(entry["trusted"] is bool && (bool)entry["trusted"]))
                    {
                        list[phoneAlvrName] = new Dictionary<string, object> {
                            { "display_name", "Pocket XR" }, { "current_ip", null }, { "manual_ips", new object[0] },
                            { "trusted", true }, { "connection_state", "Disconnected" },
                        };
                        root["client_connections"] = list;
                        changed = true;
                    }
                }
                if (changed)
                {
                    File.Copy(file, file + ".before-pocketxr", true);
                    File.WriteAllText(file, Json.Serialize(root));
                    Log.Line("ALVR: trusted the phone and set the glasses' view in its settings file");
                }
            }
            catch (Exception e) { Log.Line("ALVR settings: " + e.Message); }
            return false;
        }

        /**
         * ALVR's own hand gestures, off: Pocket XR sends the tracked hands' pinch as the trigger itself, the same pinch as
         * in its Space; ALVR's guess from finger distances did nothing with the glasses' hands (8 November 2026).
         */
        static Dictionary<string, object> HandGestures(Dictionary<string, object> settings)
        {
            var controllers = (Dictionary<string, object>)((Dictionary<string, object>)settings["headset"])["controllers"];
            var content = (Dictionary<string, object>)controllers["content"];
            return (Dictionary<string, object>)content["hand_tracking_interaction"];
        }

        static bool HandGesturesOn(Dictionary<string, object> settings)
        {
            try { var h = HandGestures(settings); return h["enabled"] is bool && (bool)h["enabled"]; }
            catch { return false; }
        }

        /**
         * Constant bitrate with filler data on, or the picture freezes in the glasses: on an AMD card (AMF, RX 9070 XT,
         * HEVC and AV1 alike) a still or plain picture, such as SteamVR's ceiling, made the encoder send near-empty frames
         * for seconds after the picture changed again; the phone kept showing the last frame stuck to the head while the
         * PC's audio went on. Filler data keeps every frame at the full bitrate and ended the freezes (5 December 2026).
         */
        static bool VideoIsRight(Dictionary<string, object> video)
        {
            try
            {
                var encoder = (Dictionary<string, object>)video["encoder_config"];
                if ((string)((Dictionary<string, object>)encoder["rate_control_mode"])["variant"] != "Cbr") return false;
                if (!(encoder["filler_data"] is bool && (bool)encoder["filler_data"])) return false;
            }
            catch { return false; }
            foreach (var key in new[] { "transcoding_view_resolution", "emulated_headset_view_resolution" })
            {
                var res = (Dictionary<string, object>)video[key];
                if ((string)res["variant"] != "Scale" || Math.Abs(Convert.ToDouble(res["Scale"]) - 1.0) > 1e-6) return false;
            }
            return Math.Abs(Convert.ToDouble(video["preferred_fps"]) - 60.0) < 0.5;
        }

        static Dictionary<string, object> PathValue(object[] path, object value)
        {
            var segments = path.Select(p => (object)new Dictionary<string, object> { { "Name", p } }).ToList();
            segments.Insert(0, new Dictionary<string, object> { { "Name", "session_settings" } });
            return new Dictionary<string, object> { { "path", segments }, { "value", value } };
        }

        static void TrustOverApi(string host)
        {
            Api("POST", "/api/session/client-connections", Json.Serialize(new object[] { host,
                new Dictionary<string, object> { { "AddIfMissing", new Dictionary<string, object> { { "trusted", true }, { "manual_ips", new object[0] } } } } }));
            Api("POST", "/api/session/client-connections", Json.Serialize(new object[] { host, "Trust" }));
            Api("POST", "/api/session/client-connections", Json.Serialize(new object[] { host,
                new Dictionary<string, object> { { "SetDisplayName", "Pocket XR" } } }));
            Log.Line("ALVR: trusted " + host + " over its API");
        }

        /**
         * ALVR's dashboard, which ALVR needs running beside SteamVR: when a setting needs SteamVR restarted, ALVR asks
         * the dashboard to do it, and without one it waits forever with no picture (8 November 2026). Started minimised.
         */
        public static void StartAlvrDashboard()
        {
            if (Process.GetProcessesByName("ALVR Dashboard").Length > 0) return;
            string dir = AlvrDir;
            if (dir == null) return;
            string exe = Path.Combine(dir, "ALVR Dashboard.exe");
            if (!File.Exists(exe)) return;
            Log.Line("starting ALVR's dashboard");
            Process.Start(new ProcessStartInfo(exe) { UseShellExecute = true, WorkingDirectory = dir, WindowStyle = ProcessWindowStyle.Minimized });
        }

        /**
         * SteamVR blocks a driver after it crashed or was stopped abruptly a few times ("blocked by a previous safe mode
         * event"), and then says no headset is found. With SteamVR closed, ALVR's block is lifted.
         */
        static void UnblockAlvr()
        {
            try
            {
                string steam = SteamExe == null ? null : Path.GetDirectoryName(SteamExe);
                if (steam == null) return;
                string file = Path.Combine(steam, "config", "steamvr.vrsettings");
                if (!File.Exists(file)) return;
                var root = (Dictionary<string, object>)Json.DeserializeObject(File.ReadAllText(file));
                object driver;
                if (!root.TryGetValue("driver_alvr_server", out driver)) return;
                var d = driver as Dictionary<string, object>;
                if (d == null || !d.ContainsKey("blocked_by_safe_mode")) return;
                d.Remove("blocked_by_safe_mode");
                if (d.Count == 0) root.Remove("driver_alvr_server");
                File.Copy(file, file + ".before-pocketxr", true);
                File.WriteAllText(file, Json.Serialize(root));
                Log.Line("SteamVR had blocked ALVR (safe mode): unblocked");
            }
            catch (Exception e) { Log.Line("unblock: " + e.Message); }
        }

        public static void StartSteamVr()
        {
            if (SteamVrRunning || (DateTime.Now - startedAt).TotalSeconds < 30) return;
            startedAt = DateTime.Now;
            string steamDir = SteamExe == null ? null : Path.GetDirectoryName(SteamExe);
            if (steamDir != null) Streamer.UseOurs(steamDir);
            UnblockAlvr();
            StartAlvrDashboard();
            Log.Line("starting SteamVR for the phone");
            Process.Start(new ProcessStartInfo("steam://rungameid/250820") { UseShellExecute = true });
        }

        /** ALVR's dashboard restarts SteamVR when a setting needs it; it only has to be running. */
        public static void RestartSteamVr()
        {
            Log.Line("ALVR's view changed: its dashboard restarts SteamVR");
            startedAt = DateTime.Now;
            StartAlvrDashboard();
            Api("POST", "/api/steamvr/restart", "null");
        }
    }

    /// <summary>The paired phones' tokens.</summary>
    static class Phones
    {
        static readonly string File_ = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "PocketXR", "pc-helper.json");
        static readonly JavaScriptSerializer Json = new JavaScriptSerializer();
        static readonly object Gate = new object();

        static List<Dictionary<string, object>> Load()
        {
            try
            {
                if (!File.Exists(File_)) return new List<Dictionary<string, object>>();
                var root = (Dictionary<string, object>)Json.DeserializeObject(File.ReadAllText(File_));
                object phones;
                if (!root.TryGetValue("phones", out phones) || phones == null) return new List<Dictionary<string, object>>();
                return ((IEnumerable)phones).Cast<Dictionary<string, object>>().ToList();
            }
            catch { return new List<Dictionary<string, object>>(); }
        }

        public static bool Known(string token)
        {
            if (string.IsNullOrEmpty(token)) return false;
            lock (Gate) return Load().Any(p => (p["token"] as string) == token);
        }

        public static string Add(string name)
        {
            lock (Gate)
            {
                var list = Load();
                string token = Guid.NewGuid().ToString("N");
                list.Add(new Dictionary<string, object> { { "name", name }, { "token", token } });
                Directory.CreateDirectory(Path.GetDirectoryName(File_));
                File.WriteAllText(File_, Json.Serialize(new Dictionary<string, object> { { "phones", list } }));
                return token;
            }
        }

        public static void Forget() { lock (Gate) if (File.Exists(File_)) File.Delete(File_); }

        /** v2: the token whose SHA-256 hex is [id], or null. */
        public static string ByHash(string id)
        {
            if (string.IsNullOrEmpty(id)) return null;
            lock (Gate)
            {
                foreach (var p in Load())
                {
                    var t = p.ContainsKey("token") ? p["token"] as string : null;
                    if (!string.IsNullOrEmpty(t) && Crypto.Same(Crypto.Sha256Hex(t), id.ToLowerInvariant())) return t;
                }
                return null;
            }
        }

        /** v2: this phone has signed a request, so its bare token (v1) is refused from now on. */
        public static void MarkV2(string token)
        {
            lock (Gate)
            {
                var list = Load();
                var p = list.FirstOrDefault(x => (x["token"] as string) == token);
                if (p == null || true.Equals(p.ContainsKey("v2") ? p["v2"] : null)) return;
                p["v2"] = true;
                File.WriteAllText(File_, Json.Serialize(new Dictionary<string, object> { { "phones", list } }));
            }
        }

        public static bool IsV2(string token)
        {
            if (string.IsNullOrEmpty(token)) return false;
            lock (Gate) return Load().Any(p => (p["token"] as string) == token && p.ContainsKey("v2") && true.Equals(p["v2"]));
        }
    }

    /// <summary>Protocol v2's hashes, the same as the phone's (PcVrHelper.tokenId, PcVrHelper.sign).</summary>
    static class Crypto
    {
        public static string Hex(byte[] b) { var sb = new StringBuilder(b.Length * 2); foreach (var x in b) sb.Append(x.ToString("x2")); return sb.ToString(); }

        public static string Sha256Hex(string text)
        {
            using (var sha = System.Security.Cryptography.SHA256.Create()) return Hex(sha.ComputeHash(Encoding.UTF8.GetBytes(text)));
        }

        public static string Sign(string token, string nonce, string body)
        {
            using (var mac = new System.Security.Cryptography.HMACSHA256(Encoding.UTF8.GetBytes(token)))
                return Hex(mac.ComputeHash(Encoding.UTF8.GetBytes(nonce + "\n" + body)));
        }

        public static string Nonce()
        {
            var b = new byte[16];
            using (var rng = System.Security.Cryptography.RandomNumberGenerator.Create()) rng.GetBytes(b);
            return Hex(b);
        }

        /** Constant time, so a wrong guess says nothing of how close it was. */
        public static bool Same(string a, string b)
        {
            if (a == null || b == null || a.Length != b.Length) return false;
            int d = 0;
            for (int i = 0; i < a.Length; i++) d |= a[i] ^ b[i];
            return d == 0;
        }

        /** Checked at start: the same answers as the phone's test (PcVrHelperV2Test). */
        public static bool SelfCheck()
        {
            const string t = "0123456789abcdef0123456789abcdef";
            return Sha256Hex(t) == "3eb1bd439947eb762998e566ccc2e099c791118b2f40579cc4f7da2b5061b7f9" &&
                Sign(t, "00112233445566778899aabbccddeeff", "{\"op\":\"status\"}") == "7b5aa916a838a81cbd3415c3357c4dc0a3b964540b6dce70c7ab6ab975b092f8";
        }
    }

    /**
     * PC screens: Apollo's web API on this PC, signed in with the login the PC screens setup saved, to type a phone's
     * pairing PIN for the user and give it the permissions a PC screen needs.
     */
    static class Apollo
    {
        static readonly string LoginFile = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "PocketXR", "apollo-login.json");
        static readonly JavaScriptSerializer Json = new JavaScriptSerializer();
        /** Launch, view, list, all input and clipboard: what a PC screen needs, and what Apollo gives the first phone. */
        const long PcScreenPerms = 0x07031F00;

        static Apollo()
        {
            ServicePointManager.SecurityProtocol |= SecurityProtocolType.Tls12;
            // Apollo's web page has its own self-signed certificate; trusted for this PC's own address only.
            ServicePointManager.ServerCertificateValidationCallback = (sender, cert, chain, errors) =>
            {
                var r = sender as HttpWebRequest;
                return errors == System.Net.Security.SslPolicyErrors.None || (r != null && r.RequestUri.IsLoopback);
            };
        }

        /** The saved login: user name, and the password protected by Windows for this user (PowerShell's ConvertFrom-SecureString). */
        static bool Login(out string user, out string password)
        {
            user = null; password = null;
            try
            {
                if (!File.Exists(LoginFile)) return false;
                var d = (Dictionary<string, object>)Json.DeserializeObject(File.ReadAllText(LoginFile));
                user = d["username"] as string;
                string hex = d["password"] as string;
                var blob = new byte[hex.Length / 2];
                for (int i = 0; i < blob.Length; i++) blob[i] = Convert.ToByte(hex.Substring(i * 2, 2), 16);
                var plain = System.Security.Cryptography.ProtectedData.Unprotect(blob, null, System.Security.Cryptography.DataProtectionScope.CurrentUser);
                password = Encoding.Unicode.GetString(plain);
                return !string.IsNullOrEmpty(user);
            }
            catch (Exception e) { Log.Line("apollo login file: " + e.Message); return false; }
        }

        static string Call(CookieContainer cookies, string method, string url, object body)
        {
            var r = (HttpWebRequest)WebRequest.Create(url);
            r.Method = method;
            r.CookieContainer = cookies;
            r.Timeout = 5000;
            if (body != null)
            {
                var bytes = Encoding.UTF8.GetBytes(Json.Serialize(body));
                r.ContentType = "application/json";
                r.ContentLength = bytes.Length;
                using (var s = r.GetRequestStream()) s.Write(bytes, 0, bytes.Length);
            }
            using (var resp = (HttpWebResponse)r.GetResponse())
            using (var reader = new StreamReader(resp.GetResponseStream())) return reader.ReadToEnd();
        }

        static Dictionary<string, object> No(string why) { Log.Line("apollo: " + why); return new Dictionary<string, object> { { "ok", false }, { "why", why } }; }

        /** A record of the device named [name]: that name, or Apollo's numbered copy of it ("MIKE (2)"). */
        static bool SameDevice(string recordName, string name)
        {
            if (recordName == null) return false;
            if (recordName == name) return true;
            return recordName.StartsWith(name + " (") && recordName.EndsWith(")") &&
                recordName.Substring(name.Length + 2, recordName.Length - name.Length - 3).All(char.IsDigit);
        }

        /** Types [pin] into the Apollo instance on HTTP port [port] (its web page is port + 1), then sets the new client's permissions. */
        public static Dictionary<string, object> Pin(string pin, string name, int port, bool virtualDisplay = false)
        {
            string user, password;
            if (string.IsNullOrEmpty(pin)) return No("no PIN");
            if (!Login(out user, out password)) return No("no Apollo login saved: run Set up PC screens from the tray menu");
            string web = "https://localhost:" + (port + 1);
            var cookies = new CookieContainer();
            try { Call(cookies, "POST", web + "/api/login", new Dictionary<string, object> { { "username", user }, { "password", password } }); }
            catch (Exception e) { return No("Apollo sign-in failed: " + e.Message); }
            // A device pairing again: its old records go first. Apollo kept them and named the new one "MIKE (2)", so the
            // permissions below went to the old record (the Windows app's test, 20 Nov 2026), as the Mac helper found
            // with Sunshine (a certificate on two records is refused).
            try
            {
                var before = (Dictionary<string, object>)Json.DeserializeObject(Call(cookies, "GET", web + "/api/clients/list", null));
                var old = before["named_certs"] as object[] ?? (before["named_certs"] as ArrayList ?? new ArrayList()).ToArray();
                foreach (var c in old)
                {
                    var d = c as Dictionary<string, object>;
                    if (d == null || !SameDevice(d["name"] as string, name) || !d.ContainsKey("uuid")) continue;
                    Call(cookies, "POST", web + "/api/clients/unpair", new Dictionary<string, object> { { "uuid", d["uuid"] } });
                    Log.Line("apollo: old record \"" + d["name"] + "\" removed before pairing " + name + " again");
                }
            }
            catch (Exception e) { Log.Line("apollo old records: " + e.Message); }
            // The phone is waiting at its PIN step by now, or will be in a moment.
            bool typed = false;
            for (int i = 0; i < 10 && !typed; i++)
            {
                try
                {
                    var answer = (Dictionary<string, object>)Json.DeserializeObject(Call(cookies, "POST", web + "/api/pin", new Dictionary<string, object> { { "pin", pin }, { "name", name } }));
                    typed = answer.ContainsKey("status") && true.Equals(answer["status"]);
                }
                catch (Exception e) { Log.Line("apollo pin: " + e.Message); }
                if (!typed) Thread.Sleep(1000);
            }
            if (!typed) return No("Apollo did not take the PIN");
            Log.Line("apollo: PIN typed for " + name + " on port " + port);
            // The new client's permissions: Apollo gives a phone after the first only list and view.
            for (int i = 0; i < 10; i++)
            {
                try
                {
                    var list = (Dictionary<string, object>)Json.DeserializeObject(Call(cookies, "GET", web + "/api/clients/list", null));
                    var clients = list["named_certs"] as object[] ?? (list["named_certs"] as ArrayList ?? new ArrayList()).ToArray();
                    Dictionary<string, object> mine = null;
                    foreach (var c in clients) { var d = c as Dictionary<string, object>; if (d != null && SameDevice(d["name"] as string, name)) mine = d; }
                    if (mine != null)
                    {
                        long perm = Convert.ToInt64(mine["perm"]);
                        // A client that cannot ask for a virtual display itself (Moonlight on Linux and macOS: the Steam
                        // Deck and Mac apps send "virtual") gets Apollo's "always use virtual display", so each of its
                        // PC screens is its own display, not the PC's main one.
                        bool vdWanted = virtualDisplay && !true.Equals(mine.ContainsKey("always_use_virtual_display") ? mine["always_use_virtual_display"] : null);
                        if ((perm & PcScreenPerms) != PcScreenPerms || vdWanted)
                        {
                            // A full replace: every field back as it was, the permissions widened.
                            var update = new Dictionary<string, object>();
                            foreach (var k in new[] { "uuid", "name", "display_mode", "do", "undo", "enable_legacy_ordering", "allow_client_commands", "always_use_virtual_display" })
                                if (mine.ContainsKey(k)) update[k] = mine[k];
                            update["perm"] = perm | PcScreenPerms;
                            if (virtualDisplay) update["always_use_virtual_display"] = true;
                            Call(cookies, "POST", web + "/api/clients/update", update);
                            Log.Line("apollo: permissions for " + name + " set to 0x" + (perm | PcScreenPerms).ToString("X") + (virtualDisplay ? ", always a virtual display" : ""));
                        }
                        return new Dictionary<string, object> { { "ok", true } };
                    }
                }
                catch (Exception e) { Log.Line("apollo clients: " + e.Message); }
                Thread.Sleep(1000);
            }
            return new Dictionary<string, object> { { "ok", true }, { "why", "paired; permissions not checked" } };
        }
    }

    /** PC screens: the setup script built into this helper, run with admin rights (Windows asks). */
    static class PcScreens
    {
        public static bool SetUp
        {
            get
            {
                string apollo = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Apollo", "config", "pocketxr_screen2.conf");
                return File.Exists(apollo);
            }
        }

        public static void RunSetup()
        {
            try
            {
                string script = Path.Combine(Path.GetTempPath(), "PocketXR-PC-Screens.ps1");
                using (var res = System.Reflection.Assembly.GetExecutingAssembly().GetManifestResourceStream("PcScreens.ps1"))
                using (var file = File.Create(script)) res.CopyTo(file);
                Process.Start(new ProcessStartInfo("powershell.exe", "-NoProfile -ExecutionPolicy Bypass -File \"" + script + "\"") { UseShellExecute = true, Verb = "runas" });
                Log.Line("PC screens setup started");
            }
            catch (Exception e) { Log.Line("PC screens setup: " + e.Message); }
        }
    }

    /// <summary>
    /// The PC's own sound device, back after PC screens. Apollo switches the PC to Steam Streaming Speakers while it streams
    /// and switches back after, but a second Apollo started meanwhile remembers Steam Streaming Speakers as the PC's own and
    /// switches back to those (Mike's PC, 19 Nov 2026: he had to choose his speakers again by hand). So every 2 s: the
    /// default device that is not Steam Streaming Speakers is remembered; once Steam Streaming Speakers is the default with
    /// no PC screen streaming (no Apollo virtual display on the desktop) for 4 s, after one was, the remembered one is set
    /// back. Someone who picks Steam Streaming Speakers themselves, with no stream before, is left alone.
    /// </summary>
    static class SoundKeeper
    {
        static readonly string SavedFile = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "PocketXR", "sound-device.txt");

        public static void Start()
        {
            new Thread(Run) { IsBackground = true, Name = "sound" }.Start();
        }

        static void Run()
        {
            string saved = null;
            try { if (File.Exists(SavedFile)) saved = File.ReadAllText(SavedFile).Trim(); } catch { }
            bool streamed = false;
            int quiet = 0;
            while (true)
            {
                try
                {
                    string now = DefaultDevice();
                    bool streaming = Streaming();
                    if (streaming) streamed = true;
                    if (now != null && !IsStreamingSpeakers(now))
                    {
                        if (now != saved)
                        {
                            saved = now;
                            try { Directory.CreateDirectory(Path.GetDirectoryName(SavedFile)); File.WriteAllText(SavedFile, saved); } catch { }
                        }
                        if (!streaming) streamed = false;
                        quiet = 0;
                    }
                    else if (now != null && !streaming && streamed && saved != null)
                    {
                        if (++quiet >= 2)
                        {
                            SetDefault(saved);
                            Log.Line("sound: PC screens ended with Steam Streaming Speakers chosen; the PC's own device is back (" + saved + ")");
                            streamed = false;
                            quiet = 0;
                        }
                    }
                    else quiet = 0;
                }
                catch (Exception e) { Log.Line("sound: " + e.Message); }
                Thread.Sleep(2000);
            }
        }

        /// <summary>Steam Streaming Speakers (Apollo's and Sunshine's silent device), by the device's adapter name.</summary>
        static bool IsStreamingSpeakers(string id)
        {
            int dot = id.LastIndexOf('.');
            string guid = dot >= 0 ? id.Substring(dot + 1) : id;
            using (var k = Registry.LocalMachine.OpenSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\MMDevices\Audio\Render\" + guid + @"\Properties"))
            {
                var adapter = k == null ? null : k.GetValue("{b3f8fa53-0004-438e-9003-51a46e139bfc},6") as string;
                return adapter != null && adapter.IndexOf("Steam Streaming", StringComparison.OrdinalIgnoreCase) >= 0;
            }
        }

        /// <summary>A PC screen streams: one of Apollo's virtual displays (SudoMaker's adapter) is on the desktop.</summary>
        static bool Streaming()
        {
            var d = new DISPLAY_DEVICE();
            d.cb = System.Runtime.InteropServices.Marshal.SizeOf(d);
            for (uint i = 0; EnumDisplayDevices(null, i, ref d, 0); i++)
            {
                if ((d.StateFlags & 1) != 0 && d.DeviceString != null && d.DeviceString.IndexOf("SudoMaker", StringComparison.OrdinalIgnoreCase) >= 0) return true;
                d.cb = System.Runtime.InteropServices.Marshal.SizeOf(d);
            }
            return false;
        }

        static string DefaultDevice()
        {
            var e = (IMMDeviceEnumerator)new MMDeviceEnumerator();
            try
            {
                IMMDevice dev;
                if (e.GetDefaultAudioEndpoint(0, 0, out dev) != 0 || dev == null) return null;
                string id;
                dev.GetId(out id);
                System.Runtime.InteropServices.Marshal.ReleaseComObject(dev);
                return id;
            }
            finally { System.Runtime.InteropServices.Marshal.ReleaseComObject(e); }
        }

        static void SetDefault(string id)
        {
            var p = (IPolicyConfig)new PolicyConfigClient();
            try { for (int role = 0; role < 3; role++) p.SetDefaultEndpoint(id, role); }
            finally { System.Runtime.InteropServices.Marshal.ReleaseComObject(p); }
        }

        [System.Runtime.InteropServices.DllImport("user32.dll", CharSet = System.Runtime.InteropServices.CharSet.Unicode)]
        static extern bool EnumDisplayDevices(string device, uint index, ref DISPLAY_DEVICE info, uint flags);

        [System.Runtime.InteropServices.StructLayout(System.Runtime.InteropServices.LayoutKind.Sequential, CharSet = System.Runtime.InteropServices.CharSet.Unicode)]
        struct DISPLAY_DEVICE
        {
            public int cb;
            [System.Runtime.InteropServices.MarshalAs(System.Runtime.InteropServices.UnmanagedType.ByValTStr, SizeConst = 32)] public string DeviceName;
            [System.Runtime.InteropServices.MarshalAs(System.Runtime.InteropServices.UnmanagedType.ByValTStr, SizeConst = 128)] public string DeviceString;
            public int StateFlags;
            [System.Runtime.InteropServices.MarshalAs(System.Runtime.InteropServices.UnmanagedType.ByValTStr, SizeConst = 128)] public string DeviceID;
            [System.Runtime.InteropServices.MarshalAs(System.Runtime.InteropServices.UnmanagedType.ByValTStr, SizeConst = 128)] public string DeviceKey;
        }

        [System.Runtime.InteropServices.ComImport, System.Runtime.InteropServices.Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
        class MMDeviceEnumerator { }

        [System.Runtime.InteropServices.ComImport, System.Runtime.InteropServices.Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"),
         System.Runtime.InteropServices.InterfaceType(System.Runtime.InteropServices.ComInterfaceType.InterfaceIsIUnknown)]
        interface IMMDeviceEnumerator
        {
            [System.Runtime.InteropServices.PreserveSig] int EnumAudioEndpoints(int dataFlow, int stateMask, out IntPtr devices);
            [System.Runtime.InteropServices.PreserveSig] int GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice device);
        }

        [System.Runtime.InteropServices.ComImport, System.Runtime.InteropServices.Guid("D666063F-1587-4E43-81F1-B948E807363F"),
         System.Runtime.InteropServices.InterfaceType(System.Runtime.InteropServices.ComInterfaceType.InterfaceIsIUnknown)]
        interface IMMDevice
        {
            [System.Runtime.InteropServices.PreserveSig] int Activate(ref Guid iid, int context, IntPtr activationParams, out IntPtr iface);
            [System.Runtime.InteropServices.PreserveSig] int OpenPropertyStore(int access, out IntPtr store);
            [System.Runtime.InteropServices.PreserveSig] int GetId([System.Runtime.InteropServices.MarshalAs(System.Runtime.InteropServices.UnmanagedType.LPWStr)] out string id);
        }

        // Windows' own (undocumented, stable since Windows 7) way to choose the default device, as the Sound settings do.
        [System.Runtime.InteropServices.ComImport, System.Runtime.InteropServices.Guid("870AF99C-171D-4F9E-AF0D-E63DF40C2BC9")]
        class PolicyConfigClient { }

        [System.Runtime.InteropServices.ComImport, System.Runtime.InteropServices.Guid("F8679F50-850A-41CF-9C72-430F290290C8"),
         System.Runtime.InteropServices.InterfaceType(System.Runtime.InteropServices.ComInterfaceType.InterfaceIsIUnknown)]
        interface IPolicyConfig
        {
            [System.Runtime.InteropServices.PreserveSig] int GetMixFormat(string id, IntPtr format);
            [System.Runtime.InteropServices.PreserveSig] int GetDeviceFormat(string id, int def, IntPtr format);
            [System.Runtime.InteropServices.PreserveSig] int ResetDeviceFormat(string id);
            [System.Runtime.InteropServices.PreserveSig] int SetDeviceFormat(string id, IntPtr endpointFormat, IntPtr mixFormat);
            [System.Runtime.InteropServices.PreserveSig] int GetProcessingPeriod(string id, int def, IntPtr defaultPeriod, IntPtr minPeriod);
            [System.Runtime.InteropServices.PreserveSig] int SetProcessingPeriod(string id, IntPtr period);
            [System.Runtime.InteropServices.PreserveSig] int GetShareMode(string id, IntPtr mode);
            [System.Runtime.InteropServices.PreserveSig] int SetShareMode(string id, IntPtr mode);
            [System.Runtime.InteropServices.PreserveSig] int GetPropertyValue(string id, IntPtr key, IntPtr value);
            [System.Runtime.InteropServices.PreserveSig] int SetPropertyValue(string id, IntPtr key, IntPtr value);
            [System.Runtime.InteropServices.PreserveSig] int SetDefaultEndpoint([System.Runtime.InteropServices.MarshalAs(System.Runtime.InteropServices.UnmanagedType.LPWStr)] string id, int role);
            [System.Runtime.InteropServices.PreserveSig] int SetEndpointVisibility(string id, int visible);
        }
    }

    class Tray : ApplicationContext
    {
        const int Port = 47610;
        const string Name = "Pocket XR PC helper";
        readonly NotifyIcon icon = new NotifyIcon();
        readonly ToolStripMenuItem state = new ToolStripMenuItem("SteamVR: checking") { Enabled = false };
        readonly ToolStripMenuItem startWithWindows = new ToolStripMenuItem("Start with Windows");
        readonly SynchronizationContext ui;
        readonly System.Windows.Forms.Timer timer = new System.Windows.Forms.Timer { Interval = 3000 };
        readonly object pairGate = new object();
        readonly JavaScriptSerializer json = new JavaScriptSerializer();
        volatile bool running = true;

        public Tray()
        {
            // A Form-less context still needs a synchronization context for the question box.
            var keep = new Control();
            keep.CreateControl();
            ui = SynchronizationContext.Current ?? new WindowsFormsSynchronizationContext();

            icon.Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath) ?? SystemIcons.Application;
            icon.Text = Name;
            var menu = new ContextMenuStrip();
            menu.Items.Add(new ToolStripMenuItem(Name) { Enabled = false });
            menu.Items.Add(state);
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add("Start SteamVR now", null, (s, e) => Pc.StartSteamVr());
            menu.Items.Add("Set up PC screens...", null, (s, e) => PcScreens.RunSetup());
            startWithWindows.Checked = Install.StartsWithWindows;
            startWithWindows.Click += (s, e) => { Install.SetStartWithWindows(!Install.StartsWithWindows); startWithWindows.Checked = Install.StartsWithWindows; };
            menu.Items.Add(startWithWindows);
            menu.Items.Add("Forget phones", null, (s, e) => { Phones.Forget(); Balloon("Phones forgotten. Each will ask again next time."); });
            menu.Items.Add(new ToolStripSeparator());
            menu.Items.Add("Quit", null, (s, e) => { running = false; icon.Visible = false; ExitThread(); });
            icon.ContextMenuStrip = menu;
            icon.Visible = true;

            timer.Tick += (s, e) => UpdateState();
            timer.Start();
            UpdateState();

            new Thread(Discovery) { IsBackground = true, Name = "discovery" }.Start();
            new Thread(Requests) { IsBackground = true, Name = "requests" }.Start();
            SoundKeeper.Start();
            AlreadyRunning.Listen(ui, () => Balloon("Already running. Its menu is on the Pocket XR icon by the clock (under ^ if it's hidden)."));
            Log.Line("listening on port " + Port);
            Balloon(Environment.GetCommandLineArgs().Contains("--installed")
                ? "Installed. It starts with Windows, and Pocket XR can now start SteamVR from your phone."
                : "Ready. Pocket XR can start SteamVR from your phone.");
        }

        void Balloon(string text) { icon.ShowBalloonTip(4000, Name, text, ToolTipIcon.Info); }

        void UpdateState()
        {
            string s;
            if (Pc.SteamExe == null) s = "Steam is not installed";
            else if (Pc.AlvrDir == null) s = "ALVR's streamer is not set up";
            else s = Pc.SteamVrRunning ? "SteamVR: running" : "SteamVR: off";
            state.Text = s;
        }

        void Discovery()
        {
            using (var udp = new UdpClient(Port))
            {
                while (running)
                {
                    try
                    {
                        var from = new IPEndPoint(IPAddress.Any, 0);
                        var data = udp.Receive(ref from);
                        if (Encoding.ASCII.GetString(data).StartsWith("POCKETXR-FIND"))
                        {
                            var reply = Encoding.UTF8.GetBytes("POCKETXR-HERE 1 " + Port + " " + Environment.MachineName);
                            udp.Send(reply, reply.Length, from);
                        }
                    }
                    catch (Exception e) { Log.Line("udp: " + e.Message); Thread.Sleep(500); }
                }
            }
        }

        void Requests()
        {
            var tcp = new TcpListener(IPAddress.Any, Port);
            tcp.Start();
            while (running)
            {
                TcpClient client;
                try { client = tcp.AcceptTcpClient(); }
                catch { continue; }
                ThreadPool.QueueUserWorkItem(_ => Serve(client));
            }
        }

        void Serve(TcpClient client)
        {
            using (client)
            {
                try
                {
                    client.ReceiveTimeout = 3000;
                    var stream = client.GetStream();
                    var reader = new StreamReader(stream);
                    var writer = new StreamWriter(stream) { AutoFlush = true };
                    var request = (Dictionary<string, object>)json.DeserializeObject(reader.ReadLine() ?? "{}");
                    if (Text(request, "op") == "hello")
                    {
                        writer.WriteLine(json.Serialize(Signed(reader, writer)));
                        return;
                    }
                    // v1: a phone that has signed before never sends its bare token, so this is someone else's copy.
                    if (Phones.IsV2(Text(request, "token")))
                    {
                        Log.Line("tcp: a bare token from a phone that uses v2: refused");
                        writer.WriteLine(json.Serialize(new Dictionary<string, object> { { "ok", false }, { "why", "update Pocket XR" } }));
                        return;
                    }
                    writer.WriteLine(json.Serialize(Answer(request)));
                }
                catch (Exception e) { Log.Line("tcp: " + e.Message); }
            }
        }

        static string Text(Dictionary<string, object> r, string key) { object v; return r.TryGetValue(key, out v) ? v as string : null; }

        /** Protocol v2: a nonce out, then one signed request in (see the top of this file). */
        Dictionary<string, object> Signed(StreamReader reader, StreamWriter writer)
        {
            var notPaired = new Dictionary<string, object> { { "ok", false }, { "why", "not paired" } };
            string nonce = Crypto.Nonce();
            writer.WriteLine(json.Serialize(new Dictionary<string, object> { { "ok", true }, { "v", 2 }, { "nonce", nonce } }));
            var env = (Dictionary<string, object>)json.DeserializeObject(reader.ReadLine() ?? "{}");
            string body = Text(env, "body"), auth = Text(env, "auth");
            string token = Phones.ByHash(Text(env, "id"));
            if (token == null || body == null || auth == null || !Crypto.Same(Crypto.Sign(token, nonce, body), auth.ToLowerInvariant()))
            {
                Log.Line("tcp: a v2 request that does not check out: refused");
                return notPaired;
            }
            var request = json.DeserializeObject(body) as Dictionary<string, object>;
            if (request == null) return notPaired;
            Phones.MarkV2(token);
            request["token"] = token;
            return Answer(request);
        }

        Dictionary<string, object> Answer(Dictionary<string, object> request)
        {
            string op = Text(request, "op");
            if (op == "pair") return Pair(Text(request, "phone") ?? "A phone");
            if (!Phones.Known(Text(request, "token"))) return new Dictionary<string, object> { { "ok", false }, { "why", "not paired" } };
            // PC screens.
            if (op == "apollo-pin")
            {
                object port;
                int p = request.TryGetValue("port", out port) ? Convert.ToInt32(port) : 47989;
                object vd;
                bool wantsVirtual = request.TryGetValue("virtual", out vd) && true.Equals(vd);
                return Apollo.Pin(Text(request, "pin"), Text(request, "name") ?? "Pocket XR", p, wantsVirtual);
            }
            if (op == "screens-setup") return ScreensSetup(Text(request, "phone") ?? "A phone");
            bool steam = Pc.SteamExe != null;
            bool alvr = Streamer.Installed || Streamer.Matches(Pc.AlvrDir);
            if (op == "idr")
            {
                Pc.Api("POST", "/api/insert-idr", "null");
                return new Dictionary<string, object> { { "ok", true } };
            }
            if ((op == "start" || op == "status") && steam && alvr && Pc.SteamVrRunning) Pc.StartAlvrDashboard();
            if (op == "start" && steam && alvr)
            {
                // Pocket XR's own ALVR in place of another version, before its settings are set.
                if (!Pc.SteamVrRunning) Streamer.UseOurs(Path.GetDirectoryName(Pc.SteamExe));
                if (Pc.Prepare(Text(request, "alvr"))) Pc.RestartSteamVr();
                Pc.StartSteamVr();
            }
            else if (op == "status" && steam && alvr && Pc.SteamVrRunning)
            {
                Pc.Prepare(Text(request, "alvr"));
            }
            return new Dictionary<string, object> {
                { "ok", true }, { "pc", Environment.MachineName }, { "steam", steam }, { "alvr", alvr }, { "steamvr", Pc.SteamVrState },
            };
        }

        /// <summary>PC screens: asks the PC's user, then runs the setup (Windows then asks for admin rights).</summary>
        Dictionary<string, object> ScreensSetup(string phone)
        {
            lock (pairGate)
            {
                var done = new ManualResetEvent(false);
                bool yes = false;
                ui.Post(_ =>
                {
                    using (var owner = new Form { TopMost = true, ShowInTaskbar = false })
                    {
                        yes = MessageBox.Show(owner, phone + " asks to set up PC screens on this PC: more screens from this PC in your glasses, and optionally use away from home.\n\nSet it up now? Windows asks for permission next.",
                            Name, MessageBoxButtons.YesNo, MessageBoxIcon.Question) == DialogResult.Yes;
                    }
                    done.Set();
                }, null);
                if (!done.WaitOne(TimeSpan.FromSeconds(120)) || !yes) return new Dictionary<string, object> { { "ok", false }, { "why", "not now" } };
                PcScreens.RunSetup();
                return new Dictionary<string, object> { { "ok", true } };
            }
        }

        /// <summary>Asks the PC's user once, on the tray's thread; one question at a time.</summary>
        Dictionary<string, object> Pair(string phone)
        {
            lock (pairGate)
            {
                var done = new ManualResetEvent(false);
                bool allowed = false;
                ui.Post(_ =>
                {
                    using (var owner = new Form { TopMost = true, ShowInTaskbar = false })
                    {
                        var answer = MessageBox.Show(owner, phone + " wants to use this PC with Pocket XR (PC screens and PC VR).\n\nAllow it?",
                            Name, MessageBoxButtons.YesNo, MessageBoxIcon.Question);
                        allowed = answer == DialogResult.Yes;
                    }
                    done.Set();
                }, null);
                if (!done.WaitOne(TimeSpan.FromSeconds(60)) || !allowed)
                {
                    Log.Line("pairing not allowed for " + phone);
                    return new Dictionary<string, object> { { "ok", false }, { "why", "not allowed on the PC" } };
                }
                string token = Phones.Add(phone);
                Log.Line("paired " + phone);
                ui.Post(_ => Balloon(phone + " can now start SteamVR on this PC."), null);
                return new Dictionary<string, object> { { "ok", true }, { "token", token }, { "pc", Environment.MachineName } };
            }
        }
    }
}
