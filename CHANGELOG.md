# Changelog

Each release lists what changed for people using Pocket XR. Versions follow [semantic versioning](https://semver.org/).

## 1.6.97: A safer link to the PC helper

- **Your phone's PC helper key stays on your phone.** After you allow a phone on a PC, Pocket XR used to send a saved
  key with every request to the PC helper. It now proves it has that key without sending it, so nothing on the network
  can pick it up and use it again. This needs the PC helper 1.4. Older helpers keep working as before.

This was tried with builds and checks, not yet with a phone and a PC helper together.

## 1.6.96: One pointer over your PC screens

- **Only your PC's pointer shows over a PC screen on Android XR.** Android's own pointer was drawn on top of a
  streaming PC screen, so you saw two. Pocket XR now hides Android's pointer over the stream while it plays, and brings
  it back when the stream stops. Contributed by Jinx-IV, and tried on an XREAL Aura with its Android XR puck.
- **PC screens are more careful about connections.** A PC screen now opens only for a computer picked in Pocket XR
  itself, and saved pairings are reused only over a secure connection.

The pointer change was tried on the Aura. The connection change was tried with builds and checks, not yet on glasses.

## 1.6.95: A hint for YouTube's full player with Fit video

- **Pocket XR now says how to leave YouTube's full player.** With Fit video on, an app is laid out as if on a phone
  held sideways, and at that size YouTube keeps its player full. Pressing Back or YouTube's own exit button left the
  full player for a moment, then it came straight back. Now the first Back on a Fit video window shows a short note:
  Fit video keeps the player full, and pressing Fit video again leaves it. Reported by Crr66.
- Send logs now also records what the app asks for just after Back, to help pin down the rest.

This was tried with builds and checks, not yet on glasses.

## 1.6.94: Helper setup past Developer options, and a smoother trackpad

- **The helper setup no longer stops at Developer options.** On some phones Developer options showed as on, but
  Android still reported them as off, so the setup waited on that step and never moved on. It now carries on when USB
  or Wireless debugging is on, or once you have been shown that step. Reported by Mutton_Chap.
- **The "this phone only mirrors" message can be read in full.** It used to be a short pop-up that Android cuts to two
  lines. It is now a notification, and longer trackpad messages show in a dialog.
- **The trackpad no longer freezes for a moment.** Once a second the trackpad checked for plugged-in glasses, and on
  opening it read every app's name. Both could stall the phone for a few seconds on some phones, which Google Play
  showed as "app not responding". They now run in the background.
- **Hands names your glasses.** The plug-in hint on the Hands screen named the XREAL Aura whatever glasses were
  attached. It now names the glasses you have plugged in.
- **Brighter glasses camera on non-XREAL glasses.** If a glasses camera other than XREAL's starts with fixed exposure,
  Pocket XR now turns on auto exposure, and the camera settings go into Send logs. Reported by a VITURE Luma Ultra
  tester whose hand preview was nearly black.
- Also in this version, from 1.6.93 (which reached Google Play but not GitHub): hand tracking now runs in Pocket XR's
  glasses service, to keep to Google Play's rules. Hands start, stop and look the same as before.

None of this has been tried on glasses yet. The fixes come from testers' reports and logs, plus builds and checks.

## 1.6.93: Hand tracking keeps to Google Play's rules

- **Hand tracking runs in Pocket XR's glasses service.** Google Play turned down 1.6.92 because hand tracking used a
  camera service. Pocket XR reads the glasses' camera straight over USB, so it now runs as a connected-device service,
  like the rest of Pocket XR's glasses work. Hands start, stop and look the same as before.
- Also in this version, from 1.6.92 (which did not reach Google Play): the trackpad keeps clear of the phone's Back,
  Home and Recents buttons with three-button navigation.

This was tried with builds and checks, not yet with a glasses camera.

## 1.6.92: Trackpad clear of the phone's navigation buttons

- **The trackpad's bottom row is no longer under the phone's buttons.** With three-button navigation, the phone's Back,
  Home and Recents buttons covered the lower part of the trackpad's Back, Recenter and Home bar, so taps there went to
  the phone. The trackpad now sits above those buttons, or beside them in landscape. Gesture navigation and the cover
  screen look as before. Reported by dann1551.

This was tried on the Android emulator, not yet on a phone.

## 1.6.91: Helper setup that always asks for the pairing code

- **The helper setup no longer gets stuck before the pairing code.** The code is typed into a Pocket XR notification.
  With Pocket XR's notifications off, Set up helper opened Wireless debugging and then nothing asked for the code. This
  showed most with Developer options already on, where pairing is the first step. The button now says **Allow
  notifications** and opens Pocket XR's notification settings first, then **Pair with code**. The setup screen also has
  **Pair again** for a phone whose pairing was cleared in Settings. Reported by Mutton_Chap on a Pixel 10 Fold.
- **The PC wake relay is easier to find.** It was tucked away in the trackpad Menu's Help and more. It is now on the
  PC screens page (Settings, then PC screens), under your PC screens, showing whether it is on. Each PC screen's Set up
  has it too, next to Away from home. A short line says what it does: it wakes your sleeping PC when you connect from
  away, so keep it on, on a spare phone left at home on your Wi-Fi.
- The magnetometer yaw hold (Developer, off by default) now works through the shell helper and reads the glasses'
  field correctly. It stays off by default.

The helper setup steps were tried on the Android emulator, not yet on a phone.

## 1.6.90: 6DoF on the XREAL Aura in the normal Space, and hands on VITURE

- **6DoF in the Space on the Aura.** Turn off Head tracking and 3D in Pocket XR's Settings, then turn on Spatial
  Anchor in the glasses' own menu. The glasses then hold the picture in the room as you lean in and move. Pocket XR
  used to turn Spatial Anchor off again each time the glasses reconnected, which undid it after a re-plug. It now
  leaves it on while Head tracking is off. With Head tracking on it still goes off, so the picture doesn't move twice.
- Steady mode in 6DoF is unchanged and still holds the wide screen still in the room.
- **Hand tracking on VITURE glasses with a camera.** The Luma Pro, Luma Cyber, Luma Ultra and Beast have a camera on
  the front, which Pocket XR now picks as the glasses' hand camera. Open Hands and tap Start to point, pinch and drag.
  Their camera carries its maker's USB id, not VITURE's, so Pocket XR now knows it by that. Not yet tried on VITURE
  glasses, so Send logs after trying helps a lot. The plain Luma, Pro and Pro 2 have no camera.

The Spatial Anchor steps were tried on a Galaxy Z Flip 7 with an XREAL Aura. Leaving it on after a re-plug, and hand
tracking on VITURE glasses, are new and not yet tried on the glasses.

## 1.6.89: Your windows stay in the glasses while the phone is locked

- **Use your windows with the phone locked.** Locking the phone hid every app window in the glasses until you
  unlocked it again. Android kept the windows in the same group as the phone's own screen, so they slept and locked
  with it. Each window now gets a group of its own, so your apps keep showing and working in the glasses while the
  phone is locked. Asked for by Mike, and tried on a Galaxy Z Flip 7 with an XREAL Aura with the phone locked.
- If something looks wrong, Developer settings has "Windows stay awake when the phone sleeps", now on by default.
  Turning it off goes back to the old behaviour for windows you open after.

This is on Android 14 and up. Other phones than the Flip 7 haven't been tried yet.

## 1.6.88: The Space opens when the helper starts, and locking keeps your windows

- **The Space opens as soon as the helper starts.** Tapping Start on the helper screen started the helper, but the
  Space only opened after the phone was locked and unlocked. Now it opens straight away. Found by Mike on a Galaxy
  Z Flip 7.
- **Locking the phone no longer closes your windows.** With a Space open, locking the phone turned every window into
  "closed, Reopen or Close", so each had to be reopened by hand. Android hides apps while the phone is locked, and
  Pocket XR took that as the app closing. Now the windows come back by themselves after you unlock. A window whose
  app really closed still shows the card. This likely happened in earlier versions too. Found by Mike on a Galaxy
  Z Flip 7 with an XREAL Aura.

Both fixes come from the Flip 7's logs and haven't been tried on a phone yet.

## Add-on 1.3.4: a cursor you can see on white pages, and a back arrow

- **The cursor shows on white pages.** In a full screen app the add-on's cursor was a thin white ring, easy to lose
  on YouTube's white pages. It now has a dark edge round the ring. Black is see-through on the glasses, so the edge
  only shows over bright pages. Asked for by Crr66 (Galaxy S20, VITURE Luma XR). Not yet tried on glasses.
- **A back arrow on the setup page.** The add-on's "Two optional services" page has a back arrow at the top. Asked
  for by Mike. Not yet tried on a phone.

## 1.6.87: No more Shizuku, Pocket XR sets up its own helper

- **Pocket XR has its own helper.** App windows in the Space need shell rights. Until now that meant installing and
  starting Shizuku. Pocket XR now pairs its own helper once over Wireless debugging, and nothing else needs
  installing. If you already use Shizuku, it keeps working. You can switch either way in Settings, Pocket XR helper.
  Asked for by Mike.
- **One button sets it up.** The tour, the red Flat mode banner and Settings all have one Set up helper button. Each
  tap does the next step. It opens About phone if Developer options are off. Then it opens Wireless debugging with
  the pairing code notification ready. Once you've paired, it starts the helper and brings Pocket XR back. After a
  phone restart, Start helper opens Wireless debugging if it's off and starts as soon as you turn it on.
- **The Flat mode banner goes once the helper runs.** It used to stay after the helper started. Now it clears, and
  the Space replaces the flat home. Found by Mike on a Galaxy Z Flip 7.
- **The helper screen has a back button**, and shows Ready once the helper is running.
- **Full SBS stays after a replug.** A Space opened on the phone and then moved to the glasses didn't ask for 3D
  again after the glasses were unplugged and plugged back in. Found by Mike with an XREAL Aura.
- **Scrolling the launcher no longer resizes a window behind it.** A window still held by its bar is let go when the
  launcher opens. Found by Mike on a Galaxy Z Flip 7.
- The helper's text is in every language the app has. These are machine translations and haven't been reviewed by
  native speakers yet.

Tried on Mike's Galaxy Z Flip 7 with an XREAL Aura in a test build: the helper started and opened app windows, Full
SBS stayed after a replug, and the launcher fix held. The one-button setup and the banner clearing came after that
test and aren't tried on a phone yet.

## 1.6.86: The launcher stays put after Recentre and closing apps

- **Recentre keeps the launcher open.** Pressing Recentre on the launcher used to close it. With no windows open that
  left an empty Space. Now the launcher stays open and comes back in front of you. Steady keeps it open too. The
  buttons that open something (PC screen, Notifications, Control panel) still close it. Asked for by a tester with a
  VITURE neckband and XREAL Air 2 Pro (issue #273).
- **Closing your last window brings the launcher back.** Closing the last window from its card left nothing in front
  of you. Now the launcher opens where you look. Same tester and issue.

Not tried on glasses yet, by Mike or the tester.

## 1.6.85: Sharper, brighter wallpapers that move, and a new Ringed planet

- **Wallpapers drawn live at the glasses' own pixels.** Users said the wallpapers looked low quality, bland and
  boring. They were one small picture stretched around you, so they looked soft on glasses, and they were very dark
  and still. Now the GPU draws each scene every frame at the glasses' full sharpness. They're brighter, and the
  aurora, stars, clouds and dust move gently. Aurora, Night sky, Dusk and Studio are all redone.
- **Ringed planet, a new scene.** A banded gas giant with wide rings and a small moon, seen from the surface of an
  airless moon. Its clouds turn slowly. Asked for by Mike.
- **Night sky has a lake.** The ground below you is now a still lake that mirrors the Milky Way and the stars. Dusk's
  ground fades smoothly into the distance. Both looked blocky in the first test build (Mike, XREAL Aura).
- **Darken the lenses (on by default).** On glasses with a dimming film, like the XREAL Aura, the lenses go dark while
  a wallpaper shows, so the scene covers the room. They go back to your level when the Space ends.
- **Motion switch (on by default).** Turn it off to keep a scene still.
- **Brightness starts at 100 %.** Everyone starts at full brightness again. The old default was 70 %.
- **Wallpaper on the cover screen.** The trackpad Menu on the Flip's cover screen has the Wallpaper tile too. If the
  phone is locked, it asks you to unlock first.
- The phone's wallpaper previews are now pictures made by the same shaders, so what you pick is what you get.

Tried on Mike's XREAL Aura with a Galaxy Z Flip 7 in the first test build. Night sky, Dusk, Aurora and Studio ran,
and Mike said they "look great". The lake, Dusk's new ground and Ringed planet are only checked in a PC render of the
same shaders, not on glasses yet.

## 1.6.84: Steadier head tracking as XREAL glasses warm up

- **Less drift while the glasses warm up.** XREAL One family glasses (One, One Pro, Aura) carry a factory table of how
  their gyro's drift changes with temperature. Pocket XR now reads it and corrects the gyro for the glasses'
  temperature, so the view should creep sideways less in the first minutes of wear. Uses the Factory calibration
  switch, on by default. Asked for by Mike.
- **Stricter about learning drift while you wear the glasses.** With that table in use, and the drift measured while
  the glasses lay still, Pocket XR no longer guesses the sideways drift from your head while worn. A slow turn of the
  head can't be mistaken for drift any more. Other glasses learn as before.
- **Magnetometer yaw hold (Developer, off by default).** A new switch in the trackpad's Menu, Developer, uses the
  glasses' magnetometer to pull slow sideways drift back. It ignores readings when something nearby bends the field.
  It is off until testers have tried it.
- **Told to replug when the glasses go quiet.** Sometimes the glasses stop sending head tracking and refuse to
  reconnect while still plugged in, and the Space stayed stuck to your head with no explanation. Now the glasses and
  the head tracking screen say "The glasses stopped sending head tracking. Unplug them and plug them back in." The log
  also notes when the last 3D switch came, to find out what sets it off. Seen by Mike on an XREAL Aura.
- **Saved YouTube windows open again on the VITURE neckband.** A window restored from a saved Space could fail when
  the app had changed its start screen since. Pocket XR now tries once more with the app's current start screen.
  Photos, Chrome and Play Store windows that go empty a few seconds after opening are not fixed yet; the log now says
  where their apps went, to find out why. Reported by a tester with a VITURE neckband and XREAL Air 2 Pro.

Tried on Mike's XREAL Aura with a Galaxy Z Flip 7: the temperature correction runs (the Aura read 28.7 to 33.4 °C),
and the magnetometer sends about 400 readings a second. Whether the yaw hold keeps the view steadier is not yet known.
The replug notice is checked with builds only; the glasses haven't gone quiet with it installed yet. The neckband fix
is not yet tried on a neckband.

## 1.6.83: Rate Pocket XR on Google Play

- **Rate Pocket XR without leaving it.** In the Google Play version, Google Play's own rating sheet can now come up
  once on the phone, right after you close a Space. It only comes after a session of 10 minutes or more with a window
  open, and never on your first day. Google Play decides whether it actually shows. You can also rate Pocket XR any
  time from Help and more, Rate Pocket XR on Google Play. Asked for by Mike.
- **Copies from GitHub now say Pocket XR is on Google Play.** The Menu's card that asked people to join the Play
  testers now links to Pocket XR's Play page, with the steps to keep your settings when you switch.
- **Library updates.** OkHttp and Bouncy Castle (used by PC screens) have security fixes. The OpenXR loader for PC VR
  on Android XR and the build tools are newer too.

Checked with unit tests and builds. Not yet tried on a phone or with glasses. Google Play's rating sheet only appears
on a copy installed from Play.

## 1.6.82: An update no longer starts Pocket XR by itself

- **An update no longer starts Pocket XR by itself.** After an update the Glasses ready service only comes back if it
  was running before. If you tapped Exit, Pocket XR stays closed until you open it again. Asked for by a VITURE tester.

Checked with unit tests and builds. Not yet tried on a phone or with glasses.

## 1.6.81: A plain message on phones that only mirror, and SpaceWalker on the VITURE neckband

- **Phones that only mirror now say so.** On a phone without Samsung DeX that can only mirror its screen to the
  glasses, Android refuses every app on them, even through Shizuku. Open the Space used to do nothing you could see.
  Now the phone says it only mirrors and what Pocket XR needs, and later taps show that message instead of trying again
  until the glasses are plugged in again. Phones with DeX are never skipped. Reported by a tester with a Galaxy Z Flip 6.
- **Pocket XR stays open in SpaceWalker on the VITURE neckband.** Opened from SpaceWalker, the trackpad sits in
  SpaceWalker's own window. When the Space started Pocket XR moved it to the neckband's main screen, and Pocket XR was
  closed within a second every time. A trackpad in another app's window now stays where it is. A trackpad on the
  glasses still moves to the phone as before. Reported by a tester with a VITURE neckband and XREAL Air 2 Pro.

Checked with unit tests and builds. Not yet run on a phone with glasses, not tried on a Flip 6 and not tried on a
VITURE neckband.

## 1.6.80: Labels that fit in every language, and no glasses service at boot

- **Labels stay inside their tiles.** In Control Center a label that is too long for its tile is now drawn a little
  smaller, and only cut short if it still doesn't fit. Before, some Russian labels ran past the edges. The two big
  buttons on the phone's home screen grow taller for a long label instead of cutting it off. Reported in a Google Play
  review from a vivo X300 Ultra.
- **The Glasses ready service waits until you open Pocket XR.** After a restart it now starts the first time
  you open Pocket XR, or when Android asks to open it for your glasses. Android 15 refuses some of what
  that service could start at boot, and Google Play flagged it. If you tapped Exit, Pocket XR now stays closed after a
  restart too.

Checked with unit tests and builds. Not yet run on a phone with glasses, and not tried on a vivo.

## 1.6.79: Shizuku set up from the tour, and a warning for Shizuku as root

- **The Shizuku steps are in the tour.** When Shizuku isn't installed or isn't running, the tour's setup checklist
  now lists the steps to get it going with Wireless debugging. Before, it only said Shizuku's own app shows how. Once
  Shizuku is ready the checklist also reminds you to start it again after every restart.
- **Shizuku as root isn't called ready.** On Android 13 and older, Shizuku started as root can't open app windows. The
  checklist used to tick it anyway, and then every window was refused. Now it says so and shows how to start Shizuku
  with Wireless debugging instead. Thanks to a tester with a VITURE neckband.
- The new lines are in every language Pocket XR speaks.

Checked with unit tests and builds. Not yet run on a phone, and not tried on a rooted phone.

## 1.6.78: Keyboard shortcuts after a click on empty space, steadier VITURE Pro with the bridge

- **Keyboard shortcuts after a click on empty space.** Clicking an empty part of the Space now gives the keyboard back
  to the Space, so Ctrl+Alt shortcuts work again after you clicked into a window. Typing still goes to the window you
  last used. Thanks to a tester with VITURE Pro glasses.
- **A clearer selection in Apps.** The app picked with the arrow keys now has a light tile and lifts forward. Before it
  was a dark cell that the glasses barely showed.
- **Steady first generation VITURE glasses with the Glasses Bridge.** With **Experimental VITURE head tracking** on,
  Pocket XR now reads the VITURE Pro, Luma and other first generation glasses itself even when the Glasses Bridge is
  installed. Through the bridge the view slowly drifted down. The bridge still switches 2D and 3D. With the switch off
  the bridge tracks as before and reads taps.
- **Calibrate new glasses once.** On glasses Pocket XR hasn't calibrated yet, a short hint asks you to lay them flat and
  still for a few seconds. That stops the slow sideways drift of a first session, and it is remembered.
- **Mouse-only devices and Android 13.** On a device with no touchscreen, such as the VITURE neckband, the mouse arrow
  now stays visible over the trackpad screen. And when Android 13 refuses windows because Shizuku runs as root,
  Pocket XR now says so instead of retrying.

Checked with unit tests and builds; not yet run on a phone with glasses.

## 1.6.77: The Space comes back after the glasses' 3D button, and better hands with the XREAL Eye

- **The glasses' own 3D button no longer closes the Space.** Some glasses, such as the VITURE Pro, drop their display
  for a moment when you switch 2D and 3D with their own button. Pocket XR took that as an unplug and closed the Space,
  and with **Open on the glasses when plugged in** off you had to open it again by hand. Now the Space comes straight
  back in the new mode. Thanks to a tester with VITURE Pro glasses.
- **Hand tracking with the XREAL Eye.** The Eye's camera is now read as MJPEG instead of HEVC, so every picture arrives
  whole and hands are found far more often. Hands held at a comfortable height no longer count as too low, and your own
  hand may read a little further away before it is taken for one on a screen. The Aura and other glasses are
  unchanged. Thanks to jonasbark.

Checked with unit tests and builds; the 3D button change is not yet run on a phone with glasses.

## 1.6.76: A 3D button on each window, and switching windows from the keyboard

- **A 3D button on each window.** While the Space is in 3D, each app window has a 3D button next to Back. It turns
  side by side 3D on or off for that app, the same as the Menu does. Thanks to a tester with VITURE Pro glasses.
- **Full side by side.** Some 3D videos put each eye's whole picture side by side, and they looked stretched. Under
  **Side by side 3D** in the Menu, **Full side by side** now shows them in their own shape. It is remembered for each
  app.
- **Switch windows from the keyboard.** On a hardware keyboard, Ctrl+Alt+Right goes to the window on the right and
  Ctrl+Alt+Left to the one on the left, wrapping round at the ends. The window takes focus and the view turns to it.
  The arrows on their own still move the cursor and scroll pages. The full list is now Ctrl+Alt with R to recenter, A
  for Adjust all, G to arrange, L for Apps, W to close the window and Left or Right to switch windows. Like the others
  they work while the Space has the keyboard, not while an app you clicked into has it.

Checked with unit tests and builds; not yet run on a phone with glasses.

## 1.6.75: Open the Space and Wallpaper, easy to find

- **Open the Space from the trackpad.** When your glasses are connected the trackpad says so, with an **Open the
  Space** button. Without glasses it asks you to plug them in.
- **Open the Space and Wallpaper in the menu.** Two new tiles, Open the Space first.
- **A Wallpaper screen of its own.** Large pictures of each scene to choose from, your own picture or 360° panorama,
  and the sliders under them. It is the second row of Settings and no longer under Spatial windows.

Checked with unit tests and builds; not yet run on a phone with glasses.

## 1.6.74: This phone's screen as a window in the Space

- **This phone's screen in the glasses.** The launcher's new **This phone** tile, first among the apps, opens the
  phone's own screen as a window in the Space. It keeps the phone's shape, follows the window's size and the phone's
  turn, and closes with the window. Apps that protect their screen show black in it. It needs no new permission.
  On a closed Flip it mirrors the inner screen, which is off, so the window stays black. Thanks to Felix3322.

Checked with unit tests and builds; not yet run on a phone with glasses.

## 1.6.73: Mouse and keyboard shortcuts, layouts in Immersive, and Back from full screen

- **The mouse's wheel click does Adjust all.** Thanks to a tester with a VITURE Pro and a Dell mouse and keyboard.
- **Keyboard shortcuts.** On a hardware keyboard, Ctrl+Alt with R recenters, A does Adjust all, G arranges, L opens
  Apps and W closes the window. They work while the Space has the keyboard, not while an app you clicked into has it.
- **Mouse clicks no longer get lost.** A window took the keyboard while the mouse button was still down, which ended
  the pointer's hold on the mouse and dropped the click. It now takes it once the button is up.
- **Picking a layout leaves Immersive.** A layout or saved layout picked in Immersive now ends Immersive first, so the
  layout sticks instead of being undone when Immersive ends.
- **Back from a full-screen app brings the Space back.** Back went to the app, which Android moved behind without
  telling Pocket XR. Now the Space comes back in front and the app goes back into its window. Home no longer freezes
  head tracking after a full-screen app.
- **PC screens.** Back works on Android 13 to 15 and no longer leaves black screens or a "closed" card. While a PC
  screen is connecting, **Stop and show settings** takes you to the computers and settings. The mouse reaches the
  whole PC desktop when its window is smaller than its screen.
- **VITURE Pro and other first generation VITURE glasses without the Glasses Bridge.** They send no 3D switch and no
  tap data over USB, so the 3D button now says to switch 3D on the glasses or install the Bridge, and with taps on a
  notice says to shake your head to recenter or install the Bridge.
- **The circle cursor stays hidden after Full screen** until you move the pointer. Thanks to Crr66.

These were in test build 15. Checked with unit tests and builds; not yet run on glasses.

## 1.6.72: Hand tracking with the XREAL Eye, and the "Glasses ready" notification

- **Hand tracking with the XREAL Eye on the XREAL One.** Tap Start on the Hands screen and Pocket XR turns the Eye's
  camera on, waits for it to settle (a countdown shows in the glasses), and tracks your hands with it; when hands stop
  it turns the camera off again, if it turned it on. Plugging the glasses in and PC VR never turn the camera on, as
  turning it on takes the glasses off USB for a few seconds. Until now this was only in the Eye test builds, where it
  worked for a tester with a One and the Eye on a Galaxy S23 Ultra. The hand model goes back to the GPU on phones
  without Samsung's NPU, so the pointer holds still. Not yet tried on a One Pro or 1S with the Eye.
- **Tapping the "Glasses ready" notification opens Pocket XR the way its home screen icon does.** It opens the same
  screen as before. Google Play's check flags apps whose camera service could start right after the phone starts;
  Pocket XR's hand tracking only ever starts with one of its screens showing, and this removes the last link Play
  traces from the start-up service to it. Not yet tried on a device.

## 1.6.71: Choose whether Pocket XR opens when the glasses are plugged in

- **"Open on the glasses when plugged in", in the Menu.** Pocket XR opens the Space by itself whenever glasses are
  plugged in, and keeps a small "Glasses ready" service running for that from the phone's start. On an XREAL Beam Pro
  this took over its own Air Casting every time. The new switch, under Windows and glasses, is on by default; turned
  off, the service doesn't run, its notification goes, and plugging in the glasses opens nothing, so they show the
  phone or their own mode. Opening Pocket XR yourself still works. Not yet tried on a device.

## 1.6.70: Turn glasses desktop mode off again

- **Glasses desktop mode can be turned off.** "Turn on with Shizuku" and the Developer options hint switch on
  Android's desktop mode for the glasses. That setting stays on through restarts, Shizuku stopping and uninstalling
  Pocket XR, and while it is on the glasses no longer mirror the phone, so a phone's own casting has nothing to show.
  On an XREAL Beam Pro this took away its Air Casting and follow mode. Phones without DeX now get a card, "Glasses
  desktop mode is on", with "Turn off with Shizuku", which turns it off and puts back the other two settings Pocket XR
  changed; a restart finishes it. The turn-on step now says first that the phone's own casting stops. Not yet tried
  on a device.

## 1.6.69: Glasses mirror the phone again after Exit, an even curve in one tap, and 8K wallpapers

- **The glasses mirror the phone after Exit.** With the pointer on, the Google Play build kept its cursor on the
  glasses after Exit Pocket XR, so plugging them in showed black with the pointer in the middle instead of the phone.
  After Exit the cursor now stays off the glasses and their home opens nothing, until Pocket XR is opened again, the
  phone restarts or Pocket XR is updated. Not yet tried on glasses.
- **One tap on Curve for an even curve.** A tap on Curve now steps flat, 40 % and 100 %. At 40 % every part of a
  window is the same distance from your eyes, however far away or wide the window is.
- **Wallpapers up to 8K.** A chosen picture is kept at up to 8192 pixels instead of 4096, so an 8K panorama is twice
  as sharp. A picture chosen before keeps its old size until it is chosen again. Not yet tried on glasses.
- **Turn the wallpaper.** A Turn slider under the picture spins a panorama round you, from -180 to 180 degrees.
- **Full screen keeps the app on the glasses.** Full screen could lose YouTube and leave only the wallpaper; the app
  now stays until it has moved onto the glasses.

Found by Crr66.

## 1.6.68: Send logs says why Pocket XR last stopped

- **Why the last runs ended, in Send logs.** Each start now notes how Pocket XR's last runs ended (a crash, Android
  closing it, low memory, the user) and whether the phone restarted, or Android's own system restarted without a
  reboot, since the last run. On one Galaxy S21 Ultra with DeX, the phone's system restarted twice soon after the Space
  opened, which looked like a Pocket XR crash and stopped Shizuku with it. Not yet tried on a phone.
- 1.6.67 went to Google Play only; on GitHub this release brings its changes too (below).

## 1.6.67: VITURE glasses through the Glasses Bridge, a Full screen button, and shake to recenter

- **VITURE glasses with head tracking.** Pocket XR can now take head tracking from VITURE glasses (Luma XR and others)
  through the Pocket XR Glasses Bridge, a separate app compatible with VITURE glasses that is installed from GitHub.
  It also switches the glasses between 2D and 3D. Tried by Crr66 on a Luma XR with a Galaxy S20 over eleven test builds.
- **A Full screen button under app windows.** Right of Fit video, it moves the app full screen onto the glasses' own
  display, the way Netflix opens. Pocket XR stops drawing meanwhile, so a 60 fps video gets the phone's GPU to itself;
  in a window those can stutter on slower phones. The app keeps running as it moves, and Home puts it back in its
  window. Not yet tried on glasses.
- **No white bar on full screen apps.** Apps that open full screen, Netflix included, now start full screen from their
  first frame, so DeX should not give them its slim title bar. Not yet tried on an S20.
- **Shake your head to recenter.** With Taps on the glasses on, a quick left and right shake recenters, as a double tap
  does. Shake and double tap work on the first try and follow the Tap sensitivity slider.
- **Netflix after the switch to 2D:** Netflix no longer turns black or closes when the glasses switch from 3D to 2D for
  it, and Home over it opens the launcher.
- **The 3D / 2D button keeps the launcher** when no window is open.
- **Send logs shows its progress** while the logs are made ready, which can take half a minute.
- **The MultiStar hint on Samsung phones.** When 3D or Steady mode's wide picture doesn't come up, the notice now says
  that Good Lock's MultiStar ("High resolutions for external display") lifts One UI's 1920x1080 cap, and long notices
  are no longer cut off. From a tester with a Galaxy S23+ and an XREAL Aura.

Found by Crr66.

## 1.6.66: Hands on a screen no longer move the cursor, and a cursor that shows on white pages

- **Hands on a monitor or TV no longer move the cursor.** With a video playing on a monitor in front of the glasses,
  the glasses camera could take something on the screen for a hand (here a few people in a stream's audience camera)
  and move and pinch the cursor while your own hands were down. Pocket XR now works out how far away each hand is
  from its size in the camera picture and ignores any hand further than an arm can reach. Tried on a Galaxy Z Flip 7
  with an XREAL Aura: every hand on the monitor was ignored and the wearer's own hands were kept. A close-up video of
  hands near life size can still get through.
- **The cursor shows on white pages.** The cursor's dot and rings are light, so over a white page they almost
  vanished. Each now has a dark outline, which shows on a bright page and can't be seen against the room. Tried on a
  Flip 7 with an Aura.

## 1.6.65: Steady mode on phones that can't show the glasses' wide picture, and less drift after a re-plug

- **Steady mode turns itself off when the glasses' wide picture never shows.** From the same tester's new logs (Galaxy
  S23+ with an XREAL Aura): that phone drops the Aura's 3840x1080 picture, which Steady mode's Ultrawide uses just
  as 3D does. Steady mode was left on from before, so Pocket XR turned it back on at every plug-in and the glasses
  disconnected each time. Ultrawide is now watched like 3D: if it doesn't show, Pocket XR turns it off, stops
  turning Steady mode on at plug-in, and shows a notice. Steady mode's button tries again. Checked with unit tests
  from the log; not yet tried on that phone.
- **Head tracking keeps its gyro correction across re-plugs.** Glasses that have never lain still on a table had
  no gyro correction saved, so after every re-plug the picture drifted (about half a degree a second on that Aura)
  for a minute or two until Pocket XR learned it again. A correction learned while you wear the glasses is now saved
  once it has settled, and the next session starts from it. Not yet tried on glasses.

## 1.6.64: An arc for the resize corner, and 2D when the glasses' 3D never comes up

- **The resize corner is an arc round the window's corner.** The handle at a window's bottom right was two straight
  bars in an L. It is now one arc of light that follows the window's rounded corner and its curve on curved and
  Immersive windows: dim at rest, brighter as the pointer comes near, the accent when pointed at and blue while
  dragging, eased like the other window controls. It catches the pointer at least as far as before. Tried on the Aura.
- **Glasses that never show 3D go back to 2D instead of staying black.** From a tester's logs (Galaxy S23+ with an
  XREAL Aura): Pocket XR asked the glasses for 3D, the 3D picture never came up on that phone, and the glasses stayed
  black until the cable was pulled, after which 3D was asked again. Each 3D ask is now watched: with nothing shown
  for 8 seconds, or 3D dropped three times in a row, Pocket XR goes back to 2D, remembers it, shows a notice, and asks
  for 3D again only when you press the launcher's 3D button. Checked with unit tests from the log; not yet tried on
  that phone.

## 1.6.63: Steadier hand tracking, VITURE Pro 2 head tracking, and a curved Immersive screen

- **Hand tracking is steadier and pinches press when they should.** Reported by tester MrPopkorn: with windows open
  the pointer jumped, a pinch to scroll was jumpy, and pinch and hold got confused. Measured over adb on a Galaxy Z
  Flip 7 with the Aura in test builds. The aim is now filtered so a still hand holds still and a moving hand keeps
  up, and the hand model stays on the GPU while a hand is in use, which took the delay from camera to pointer from
  about 270 ms to about 60 ms. With two hand models running, an answer from the second could throw away the first's
  frame, so a pinch at the start of a swipe often did not press; that is fixed. A drag now moves 1.5 times as far as
  the hand, so a long scroll keeps the hand in the camera's view, and a drag lets go when the hand is lost or the
  fingers open instead of hanging. An edge-on pinch no longer opens the launcher (13 of his 22 had). Tried on the
  Flip 7 with the Aura; not yet tried on the One series or the Eye.
- **VITURE Pro 2 head tracking is on by default.** Reported by a tester on a Pixel 10 Pro with VITURE Pro 2 glasses:
  head lock did not work. Head tracking was off for VITURE models Pocket XR had not met, and the Pro 2 (USB 35CA:1301)
  was one. VITURE's SDK puts it with the Beast, so it now gets the Beast's head tracking. Its axes are untested, so
  the switch stays marked Experimental. Not yet tried on a Pro 2.
- **The glasses picture no longer closes in a loop of Back presses.** From the same tester's logs: after Pocket XR
  stepped aside for an app that protects its video, a Back could go round between the Space and that app about 60
  times a second until Pocket XR closed. A Back that reaches the Space now lets go of the app. Checked with unit
  tests; not yet tried on a Pixel.
- **Browsers stay in their windows.** Also from those logs: Chrome and Firefox had been saved as apps that protect
  their video after one black page, so on the Pixel they kept opening full screen in Android's own desktop. Browsers
  are no longer saved that way, and ones saved by older versions are dropped. Checked with unit tests.
- **Immersive curves the screen.** The Immersive button made a window bigger but left it flat. It now curves it by
  50 %, and leaving Immersive puts the window's own curve back. A press near the movie's edge no longer lands on a
  window Immersive has faded out. Checked with unit tests; not yet tried on the glasses.

## 1.6.62: Teams meetings stay in their window

- **A Teams meeting opens in its window, not on the phone.** Reported by tester John Davis on a Galaxy S20 FE with
  Android 11: joining a Teams meeting from Teams in a window put the meeting on the phone's screen. Pocket XR moves an
  app's new screen that lands on the phone back to its window, but only within 6 seconds of a press in that window and
  only when the app's own screen was on top. A meeting's call screen can come later than that, while Teams connects,
  and can open with Android's microphone or camera question on top, and on Android 11 Pocket XR could not tell who
  started that screen. It now watches for 20 seconds after a press and also counts a screen the window's app started,
  including on Android 11. Checked with unit tests; not yet tried with Teams.

## 1.6.61: Back straight away after a replug, steadier hands, and new-window size

- **The glasses come back straight away after being plugged in again.** Reported by tester MrPopkorn on a Galaxy S23
  Ultra with Android 17: after unplugging and plugging in the glasses, the Space took 8 to 23 seconds to come back.
  With the experimental Plain glasses display without DeX switched on, Pocket XR waited for Android to say the
  glasses' display could show apps, and Android 17 never says so, so every plug-in and every 3D switch waited out the
  full time. Pocket XR now gives up on that setting once on such a phone and opens the Space straight away. Switching
  the setting on again lets it try again. Found in his logs and checked with unit tests; not yet tried on his phone.
- **Hand tracking stays smooth with windows open.** Also from MrPopkorn's logs: when a window opened and the Space
  missed frames, Pocket XR blamed the hand model and moved it from the GPU to the CPU, where hands ran at 12 to 15
  frames a second and lagged, while the Space kept missing frames anyway. Pocket XR now starts its measurements again
  when windows open or close, and moves the hand model back to the GPU if moving it did not help. Checked with unit
  tests; not yet tried on glasses.
- **Choose the size and distance of new windows.** Asked for by MrPopkorn. The trackpad's Menu has two new sliders
  beside the curve for new windows, a size from 50 to 200 % and a distance from 0.5 to 5 m. New windows open at that
  size and distance, and Reset puts both back.

## 1.6.60: the pointer's Set up on the phone's screen

- **The phone shows where to turn the pointer on.** Reported by tester Crr66: Netflix went full screen on the glasses,
  which said to check the phone, but the phone showed only the trackpad, and the notification with Set up was easy to
  miss. Now a card at the top of the trackpad names the app, says the trackpad's Home button closes it, and has the
  pointer's Set up button. If the phone is showing something else, the trackpad comes to the front. While the pointer
  is off at other times, the trackpad shows a smaller card with the same button; Not now puts it away until Android
  turns the pointer off again in an update. Checked with unit tests; not yet tried on a phone.
- **The steps for Android's restricted settings when Pocket XR came from a file.** Crr66 also found the pointer greyed
  out in Accessibility until he opened App info, the ⋮ menu, and Allow restricted settings. Android 13 and later do
  that to apps installed from an APK file rather than an app store, the Google Play kind of Pocket XR included. When
  the pointer's app came from a file, the card and the notification now give those steps in order, with an App info
  button that opens the right app's page. Checked with unit tests; not yet tried on a phone.

## 1.6.59: Apps stay in their windows, and VITURE roll

- **Rolling your head turns the picture the right way on first generation VITURE glasses.** A user with a VITURE Pro
  XR said that when they rolled their head, the picture turned the same way and faster. These glasses send three
  angles (roll, pitch and heading), and Pocket XR put them together in the wrong order. That only came out right while
  facing the way the glasses started. Turned away, a roll leaked into a nod, and facing the other way it came out
  inverted at twice the rate. Pocket XR now puts them together heading first, then pitch, then roll. Facing the way the
  glasses started, nothing changes. This affects the Pro XR, Pro, Luma, Luma Pro and Luma XR. Checked with unit tests;
  not yet tried on glasses.

- **An app that sends itself back to the phone goes back to its window.** Reported by tester John Davis with
  Outlook: after writing an email in a window and pressing Send, Outlook took the phone's screen, and Pocket XR's
  trackpad with it, until he brought Pocket XR to the front again. Since 1.1.15 Pocket XR moves an app's new screen
  that lands on the phone back to its window, but it did so only once per task, and never for a task that was open on
  the phone before the app was opened in a window. When a task in a window is started again from outside the window
  (seen on a Galaxy Z Flip7 with a Pocket XR screen in a window), Android moves that whole task to the phone. Now, for 6 seconds after each press in a window, a task of that app that turns up on the phone goes back
  to the window, even if it was moved before or started on the phone, once per press, so Pocket XR still never fights
  Android without you pressing. Apps you have open only on the phone are still left alone. Found by reading the code
  and checked with unit tests; untested with Outlook on a phone.

- **A tip for laggy PC screens away from home.** Tailscale sends the picture through its relay servers when it can't
  link the phone and the PC directly, and the picture lags (reported by a tester reaching a Mac over a phone's
  hotspot). The PC screen page now says so under Away from home, with the usual fix: turn on UPnP or NAT-PMP on the
  home router. The PC helper's away from home setup says the same, and how to check with `tailscale ping`.

## 1.6.58: The cursor sits on the launcher's buttons in 3D

- In side by side 3D the cursor over the app launcher floated well in front of its buttons (reported on the VITURE
  Luma XR). Since 1.6.34 the launcher opens farther away so it fits each glasses' view (1.57 m on the Luma, about
  1.24 m on the XREAL Aura), but the cursor stayed 1 m out. It now sits on the launcher where it points, from the
  trackpad and from a hand. Over windows nothing changes. Checked with a geometry test; not yet tried on glasses.

## 1.6.57: Pocket XR stays available on every device

- 1.6.56's PC VR for the XREAL Aura's puck runs in landscape, which made Google Play treat a landscape screen as
  required and drop a few devices (some car systems and one tablet). Pocket XR now says landscape is not required.
  Nothing else changes.

## 1.6.56: PC VR on the XREAL Aura's puck

- **PC VR on Android XR.** On the Aura's puck, Pocket XR's home has a PC VR row. It opens SteamVR from your PC in the
  full space: the Pocket XR PC helper finds your PC and starts SteamVR as on a phone, and the device's own tracking
  moves you in 6DoF. Your hands are SteamVR controllers, a pinch is the trigger. Tried on Mike's puck with Windows:
  SteamVR at 72 frames a second, walking around, and Beat Saber with hand tracking. Android XR asks once to track your
  head, hands and room. Phones are unchanged.

## 1.6.55: Send logs includes your PC screens

- **Send logs to Mike now carries what each PC screen did.** Every PC screen runs on its own, and none of them kept
  a log, so when a PC screen kept connecting and disconnecting (Frank, on the XREAL Aura's puck) the logs had nothing
  from it. Each PC screen now keeps its own log (pcscreen.log, pcscreen2.log and so on), and Send logs puts them in
  the zip.

## 1.6.54: every PC screen on a Windows PC is found

- **PC screens 2 and 3 find your Windows PC's other screens.** With Set up my PC done, a PC running several Apollos
  ("Mike", "MIKE screen 2", "MIKE screen 3") could still show only its main one, so PC screen 2 or 3 said all 1 PC
  screens were in use (Mike's puck). The network search missed the others, and Windows and Mac PCs answer Pocket XR
  without naming them. Pocket XR now asks each PC screen's usual port as well, so every screen the PC offers, and
  Pocket XR for Windows' own host, is listed.

## 1.6.53: 3D Full SBS in Samsung DeX, and the launcher over close windows

- **3D Full SBS works in DeX.** Samsung DeX without Good Lock MultiStar's DeX high resolution gives apps on the
  glasses a smaller screen (1920x1080) even while the glasses are in their 3840x1080 3D mode, so the Space drew one
  picture and each eye got a squarish half of it (MrPopkorn, XREAL One). Pocket XR now clears that smaller size
  through Shizuku when the glasses are in 3D, so the Space gets their whole width. Tried by hand on a Flip 7 with the
  Aura; not yet tried on a One.
- **The launcher stays in front of close windows.** With the launcher open, a window closer than the launcher now
  fades out instead of showing in front of the apps in 3D, and the cursor dot stays on the app under it instead of
  floating toward you.

## 1.6.52: PC screens after a replug, and one host per PC screen

- **No more grey PC screen window after a replug.** When the glasses' screen came back (plugged in again, or their
  mode changed), a PC screen could show only a grey window with a display number, until Pocket XR was force closed
  (MrPopkorn, XREAL One). Its start brought back its old copy where it was, not in the new window. Pocket XR now
  closes the old copy first, so the PC screen opens in its window. Not yet tried with glasses.
- **A second PC screen no longer shows the first one's picture.** Typing in the address of a PC another PC screen
  already uses connected anyway, and Apollo, which gives each phone one virtual monitor, showed the same screen twice
  (MrPopkorn). Pocket XR now says the host is taken and how to add more screens to the PC (Set up my PC).
- The Screen choice's help says Mac too: Pocket XR for Mac 0.5.15 shows the Mac's own screens, external monitors
  included, on PC screens set to "Its own".

## 1.6.51: a PC screen can show the computer's own screen

- **Screen: A new one or Its own** (PC screens, Picture). A PC screen added a new screen to the computer, beside its
  own, and some people wanted the screen they already use (rayd108 on Reddit). Pick "Its own" and that PC screen shows
  the computer's main screen as it is, letterboxed if its shape differs. Each PC screen keeps its own choice, and it
  applies the next time the screen connects. Works with Apollo and Pocket XR for Windows on Windows, and with Pocket XR
  for Steam Deck 0.7.23 on Linux (KDE Plasma). Tried with a Steam Deck and with Apollo on Windows.

## 1.6.50: RayNeo Air 4 Pro and Air 3S Pro level, and the version on Google Play

- **RayNeo Air 4 Pro and Air 3S Pro no longer lie on their side:** their motion sensor sits another way up than the
  RayNeo GT's, which Pocket XR's RayNeo layout was measured on, so the picture was turned about 90 degrees (a new
  user's Send logs, Galaxy Z Fold 6). Pocket XR now picks the layout by the RayNeo plugged in: x right, y up, z back for
  the Air 4 Pro and Air 3S Pro, the GT's own for the GT. Not yet tried on RayNeo glasses.
- **The version on Google Play:** the Play copy showed its version nowhere (Crr66). The phone screen now says it where
  the GitHub copy has Check for updates.

## 1.6.49: the old add-on, on Google Play

- **Google Play offers to remove the old add-on:** Pocket XR from Google Play has the pointer and the phone's
  notifications built in, so a Pocket XR Add-on left over from the GitHub copy does nothing, and Accessibility shows
  a second, greyed out Pocket XR pointer for it (Crr66). The phone screen now offers once to remove it: Remove opens
  the add-on's App info, where Uninstall is one tap, and Not now never asks again. The GitHub copy, which still uses
  the add-on, never shows it. Not yet tried on a phone.

## 1.6.48: Pocket XR on the XREAL Aura's puck, and PC screens without glasses

- **A home of its own on Android XR:** on an Android XR device itself, such as the Aura's puck, the system shows the
  glasses and makes every app a window, so Pocket XR found no glasses and its tour kept asking for them to be plugged
  into a phone. There the app's icon now opens a home with the PC screens: each one opens as its own window you can
  move and size, "Open all PC screens" opens every paired one at once, and each shows the computer it is paired
  with. The phone's glasses tour and trackpad are left out there: a tour of its own walks through installing Pocket XR on the
  computer (Windows, Mac, or Linux and the Steam Deck), finding and pairing it, and using the windows.
- **Plugging the glasses into the puck opens nothing:** the glasses' USB plug-in opened Pocket XR's phone screen,
  which asked to plug in the glasses and offered the trackpad. On Android XR it is now ignored.
- **Closing a PC screen's window ends its session at once:** on Android XR, closing a window kills its PC screen
  within half a second, before it can tell the computer, so the computer kept the session and its extra screen (Pocket
  XR for Mac for a minute). The Pocket XR home now notices a PC screen closed with its session open and ends that
  session on the computer for it. Installed on Mike's puck; not yet seen working.
- **A hidden PC screen carries on where it was:** a window sent to the back loses its picture surface, and coming
  back started a fresh session, which ended the computer's extra screen and sent its windows to the main screen. It
  now resumes the same session (back in 0.6 s on the puck).
- **Computers nearby on the home:** the home lists the computers it finds on the Wi-Fi. Tapping one opens its PC
  screen, or sets up the first free one with it, so pairing starts from the home.
- **Unplugging the glasses ends the PC's session:** on the puck a PC screen's window stays on the puck's own display
  when the glasses are unplugged, so the stream stopped but the computer's session and its extra screen stayed. Now
  the glasses' display going ends the session and closes the PC screen, as on a phone.
- **PC screens without glasses:** the phone screen's settings have a PC screens row, so a PC screen can be opened full
  screen on the phone with no glasses plugged in. Before, PC screens opened only from the Space's launcher.
- **Leaves the glasses' display to Android XR:** the puck lists the glasses as an ordinary display, and Pocket XR's
  plug-in watcher took it for glasses plugged into a phone and was ready to open its Space there. On Android XR the
  watcher and its "glasses ready" notification are now off, and the phone screen's Show on glasses is never offered.
- **A new device's first PC screen connects at once:** pairing ended as soon as Apollo took the PIN, and the PC screen
  connected before the PC helper had given the new device its rights, so it said "Apollo is blocking this phone" and
  needed a second Connect. It now waits for the helper's answer first (at most 15 s).
- A PC screen opened straight on the device's own display no longer closes itself when Android reports a display
  change; only one that left a Space panel does.

Tried on Mike's Aura puck (Android 14): the icon opens the PC screens home, which finds his PC; one tap on it streams
his desktop in a window of its own (AV1 at 120 Hz, decode 7 to 9 ms, network 6 to 15 ms, none dropped) with sound,
mouse and keyboard; a resized window gets a fresh stream at its shape; unplugging the glasses ends the session on the
PC and removes its virtual display; plugging them in opens nothing. His Mac (Pocket XR for Mac 0.5.14) streamed to
the puck too. Not yet tried: the puck's own trackpad and hands inside a PC screen.

## Add-on 1.3.3: the next step is the highlighted button

- **App info first, then Agree and turn on:** while Android's Restricted settings may still hold the add-on back,
  App info is the highlighted button, because that is where you allow it. Once you have opened App info and come
  back, Agree and turn on is highlighted instead. Android 17 does not tell the add-on whether it is allowed yet
  (add-on 1.3.2's log: a SecurityException reading it), so opening App info counts as that step done.

Asked for by Mike on his Galaxy Z Flip 7; not yet tried on the phone.

## Add-on 1.3.2: the Restricted settings note, when Android's record cannot be read

- **The note shows even when the add-on cannot read Android's restriction record:** on Mike's Flip 7 (Android 17)
  add-on 1.3.1 could not read it and took that as "not restricted", so the note stayed hidden while Android refused.
  Now, when the record cannot be read, the note shows unless the add-on came from a store such as Google Play, and
  the log says why the read failed.

Found by Mike on his Galaxy Z Flip 7; not yet tried on the phone.

## Add-on 1.3.1: the Restricted settings note shows when it should

- **The add-on's note about Android's Restricted settings shows whenever Android still holds it back:** add-on 1.3
  showed it only when Android recorded the add-on as installed from a file. On Mike's Flip 7 it had been reinstalled
  another way, so the note stayed hidden while Android still refused. The add-on now asks Android's own restriction
  record alone, which an app from a store never has set.

Found by Mike on his Galaxy Z Flip 7; not yet tried on the phone.

## 1.6.47: Help when Android says the add-on "was denied access"

- **Clear steps for Android's Restricted settings:** on Android 13 and later, an add-on installed from a file may not
  switch on its pointer or notification access until you allow it once, and Android only says "App was denied
  access". Pocket XR's notification and the add-on's own setup screen (add-on 1.3) now say why, give the steps (App
  info, the ⋮ menu, Allow restricted settings), and have an App info button. The Google Play version of Pocket XR has
  the add-on built in and never asks. The README says the same.

Found by Mike on his Galaxy Z Flip 7; not yet tried with the new screens.

## 1.6.46: Netflix stays in 2D, and the glasses tell you to check your phone

- **No more split screen after Netflix opens:** DeX keeps Netflix inside a holder of its own that can read as empty,
  and Pocket XR left that holder out when it checked what was open. So it took Netflix for closed a few seconds
  after it opened, put the glasses back in 3D, and Netflix showed split across both eyes. The holder is now
  counted, so Netflix stays open in 2D until you close it.
- **The glasses say to check your phone:** without the add-on, a note in the middle of the view says the app needs
  the Pocket XR add-on to click and to tap the button in your phone's notification, for a few seconds before the
  app opens. The note at the bottom of the view could be cut off on smaller screen sizes.

Found by Mike with his XREAL Aura's log; not yet tried on glasses.

## 1.6.45: A button to install the add-on, and Netflix's left-over sign-in

- **Install the add-on from a button:** Netflix and other apps that protect their video play full screen on the
  glasses, where only the add-on's pointer can click. Pocket XR said so in a short message. It is now a phone
  notification with an Install add-on button, which downloads the add-on and opens Android's install prompt. If the
  add-on is there but its pointer is off, the button opens the pointer's setup instead.
- **A left-over sign-in picker no longer blocks Netflix:** Android renamed Netflix's screen after its sign-in picker
  once Netflix's own page in it closed, so nothing on it named Netflix any more. Every new start handed over to
  that hidden picker, and Home could not close it. Pocket XR now remembers the screens it saw Netflix in, closes
  them before Netflix starts again, and closes them on Home.

Found by Mike with his XREAL Aura's logs. Checked by tests of how the screens are remembered; not yet tried on
glasses.

## 1.6.44: Home closes Netflix's sign-in screen

- **Home on the trackpad closes Netflix while it asks you to sign in:** with Android's sign-in picker in Netflix's
  screen, Home found nothing of Netflix's to close, so your windows did not come back. It now finds that screen
  the same way 1.6.43 keeps it open, and Home always brings your windows back, even if nothing could be closed.

Found by Mike with his XREAL Aura's log; not yet tried on glasses.

## 1.6.43: Netflix stays open while it asks you to sign in

- **Netflix no longer seems to close at once:** when Netflix showed Android's sign-in picker, the picker filled
  Netflix's own screen, and Pocket XR took Netflix for closed and put your windows back over it. It now knows the
  task is still Netflix's by what started it. An older Netflix screen left hidden on the glasses is also closed
  before Netflix starts, so the new one is the one you see.

Found by Mike with his XREAL Aura's log. Checked by tests of how a task is matched; not yet tried on glasses.

## 1.6.42: Netflix in 3D

- **Netflix and other protected apps no longer split across your eyes in 3D:** apps that protect their video open
  full screen on the glasses, where nothing can copy them into both halves of a 3D picture. With the glasses in 3D,
  each eye saw a different half of Netflix. On XREAL glasses Pocket XR now switches them to 2D first, opens the app
  once they show it, and switches back to 3D when you close it. Glasses that switch 3D only from their own menu still
  need 3D turned off there first.

Found by Mike with his XREAL Aura's log. Checked by tests of when it switches; not yet tried on glasses.

## 1.6.41: Home closes Netflix, the wallpaper stays level, and the app search lets go

- **Home on the trackpad closes an app that plays full screen over the Space:** apps that protect their video, such
  as Netflix, open full screen on the glasses and the Space steps aside. Getting back meant leaving the app on the
  phone, with no phone screen in view. Now a click of Home on the trackpad (or the cover screen's Home) closes the
  app, as swiping it away in Recent apps does, and the Space comes back. It needs no pointer add-on. The trackpad's
  Back still goes to the app for its own pages (with the add-on), and a long press of Home still recentres.
- **The wallpaper's horizon stays level after a recentre looking down or up:** Recenter follows head tilt makes
  where you look straight ahead, and the wallpaper was tipped with it. After a recentre 31.6 degrees down, its
  horizon leaned as you turned, and behind you it sat 31.6 degrees up, so you had to look up to see it. The
  wallpaper now keeps to the real horizon and only takes the recentre's heading. Your windows still come in front
  of you as before.
- **The app search on the phone:** the field under Advanced was named "Open an app on the glasses" but filters the
  list, and its cursor kept blinking until Pocket XR was closed. The section now has that title, the field is
  called Search apps, and it lets go when you press Done, close the keyboard, clear it with its x, or hide Advanced.

From Crr66's report and log (Discussion #24, VITURE Luma XR on a Galaxy S20). The wallpaper fix is checked by tests
copying their recentre, and Home's close by tests of when it applies. None of the three is tried on glasses or a
phone yet.

## 1.6.40: 3D on XREAL glasses turns on again, and head tracking on the first plug-in

- **Head tracking works on the first plug-in:** the first time the glasses were plugged in after Pocket XR started,
  windows could stay stuck to your head until you unplugged and plugged in again. Pocket XR read the glasses' factory
  calibration (a large reply) just as head tracking connected, and the glasses then sent no head movement at all. The
  calibration saved on the phone is now used instead of reading it again, and when it must be read (glasses Pocket
  XR has not seen before) it waits until head tracking is running.
- **The launcher's 3D button turns 3D on when the glasses show 2D:** after the glasses had dropped 3D by themselves,
  Pocket XR still counted the view as 3D, so a press on 3D switched the view to 2D instead. The button now goes by what
  the glasses show, as its On and Off already did.
- **The glasses' own 3D switch is kept:** with the view in 2D, switching XREAL glasses to 3D with their own control was
  undone by Pocket XR a moment later. When the glasses switch to 3D without Pocket XR asking, the view now follows them
  and remembers it.
- **3D is asked for after the glasses reconnect:** when the glasses left USB and came back in 2D, Pocket XR asked for
  3D and then cleared that ask a moment later as part of starting the new plug-in, so 3D was never sent.

Found by Mike with his XREAL Aura's logs; not yet tried on glasses. The head tracking cause is read from two logs, not
proven. The Aura sometimes drops 3D by itself about a second after taking it, and Pocket XR asks again up to twice, as
before.

## 1.6.39: Pairing with a PC on the Google Play version

- **PC screens pair again on the Google Play version:** pairing with Sunshine or Apollo failed at once with "no such
  algorithm: RSA for provider BC". Google Play's copy of Pocket XR is made smaller before upload, and that removed
  the part of Bouncy Castle that makes the phone's pairing key, because it is only found by name. It is kept now, and
  a Play build stops if it is ever removed again. The GitHub version was never affected.

From MrPopkorn's report (issue #183). The error reproduced on an emulator with a Play-shaped 1.6.38 build, and 1.6.39's
build made the key and went on to connect. Not yet paired with a PC from the Play version itself.

## 1.6.38: The launcher's 3D button, starting with the launcher, and access kept after updates

- **The launcher's 3D button switches the glasses to 3D every time:** a press could be ignored when Pocket XR had
  already asked the glasses for 3D since they were plugged in, so nothing happened. Your press is now always sent.
- **No blank view after turning Steady mode on and straight off:** the glasses could take the "on" after the "off"
  and stay in Ultrawide with Steady mode off, which showed nothing. Pocket XR now sees it and turns Ultrawide off again.
- **The Space starts with the launcher open:** an empty Space showed nothing until you pressed Home. It now opens the
  launcher in front of you, and keeps it open through the glasses' own switch to 3D.
- **What the trackpad's buttons do:** the first time you use the trackpad with the Space up, it dims and shows what
  each button does on the glasses. It's in the Menu under Help and more, "What the buttons do", any time.
- **Access kept after updates:** on some phones an update turns off Notification access, the pointer's accessibility
  service or Display over other apps. Pocket XR now notices, says so in its log, and puts back what you had allowed.
  On the Google Play version, a notification asks you to turn Notification access and the pointer back on with one
  tap. Android's "open Pocket XR for these glasses?" question still comes once after an update, before Pocket XR
  runs, and the log now shows whether the update took it.

Found by Mike; not yet tried on glasses.

## 1.6.37: Wallpapers, so the Space can be a place

- **A wallpaper behind your windows:** Settings, Spatial windows, Wallpaper. Four scenes painted by Pocket XR itself
  (Night sky, Dusk, Aurora and Studio) or a picture of your own. They sit far away behind every window, so only your
  head's turn moves them and both eyes see them at the same depth, in 2D and in 3D. The glasses show black as the real
  room, so a wallpaper hides the room you see through them. It is off until you choose one.
- **Your own picture:** a 360 panorama (twice as wide as it is tall) goes all around you. Any other picture becomes a
  big screen ahead, as wide as you like (60 to 160 degrees), and its own colours light the space around it.
- **Made for the glasses:** the scenes are dark, so your windows stay the brightest thing in view and the glasses run
  cooler, with a Brightness slider. Their stars are drawn as sharp points at the glasses' own resolution, the scenes'
  smooth gradients use 16-bit colour so they show no bands, and no part is ever fully black (that would let the room
  show through).

Asked for by Crr66; not yet tried on glasses.

## 1.6.36: Netflix's controls really stay

- **Netflix's controls stay while you move the cursor:** 1.6.35 did not fix it. With Netflix full screen, the Space
  behind it stops, and Pocket XR then took the Space as closed and let the phone's trackpad take focus again. Every
  finger on the trackpad took focus from Netflix, which hides its controls when it loses focus. While an app is full
  screen over the Space, the trackpad now never takes focus.

Found by Crr66 with their logs; not yet tried on glasses.

## 1.6.35: Netflix's controls stay, and notices you can see on smaller glasses

- **Netflix's controls stay while you move the cursor:** with Netflix full screen, a tap brought up its controls, but
  they vanished as soon as the cursor moved, so you had to find a control blind and tap twice, and sliders could not be
  dragged. Each touch on the trackpad gave focus back to a window behind Netflix, and Netflix hides its controls when
  it loses focus. While an app is full screen over the Space, the trackpad now leaves focus alone.
- **Notices show on glasses with a smaller view:** Pocket XR's one line notices (like the 3D button's "Switch between
  2D and 3D on the glasses themselves") sat further below the middle than the VITURE Luma can show, so pressing 3D
  seemed to only close the launcher. They now stay inside the view.

Found by Crr66; not yet tried on glasses.

## 1.6.34: The launcher fits your glasses' view, and Shizuku when Android says no

- **All of the launcher is in view:** the launcher was 53 by 37 degrees, taller than every glasses' view (the VITURE
  Luma's is 44 by 26), so its top and bottom rows were cut off. It now opens far enough away to fit the view, centred
  on where you look, as it already did in Steady mode. On the Aura it looks about 80 % of its old size.
- **Asks for Shizuku when Android won't open the Space on the glasses:** on some phones Android refuses to let Pocket
  XR open on the glasses' screen ("Permission denial ... launchDisplayId"), and Pocket XR then gave up without asking
  for Shizuku, which can open it there. Now it opens the Space through Shizuku, or shows Shizuku's prompt and opens it
  once you allow it. This only helps when the glasses have their own screen (Samsung DeX in extended mode), not when
  they copy the phone's.

The launcher size was found by Crr66 and the Shizuku ask by MrPopkorn (issue #183); neither is tried on glasses yet.

## 1.6.33: Recentre places the launcher right, a level start, Pocket mode unlocks, Netflix opens clean

- **Recentre brings the launcher fully into view:** the launcher was placed one frame before the head's recentre took
  effect, so after looking up and recentring only its lower half showed until a second press. It now waits for the
  recentre.
- **No tilted Space when it starts while you move:** with the head moving as the Space started (looking down at the
  phone), the start's gravity check could wait half a minute, and the view kept the first instant's tilt meanwhile (the
  launcher opened turned by 40 degrees or more). Gravity now levels it gently while that check waits.
- **Pocket mode and the trackpad lock unlock again:** the hold to unlock was cancelled by a resting finger's tiny
  jitter, so it flickered and never finished (Galaxy S20). The finger may now drift a little, and Open trackpad no longer
  starts a second trackpad (two locks in the app overview).
- **Netflix opens without the white bar:** DeX's title bar stayed on Netflix's window for 2 to 4 seconds before Pocket
  XR made it full screen; that now happens within a fraction of a second.
- **The cursor hides during a film:** over Netflix and other protected apps the cursor ring goes after 3 seconds
  without moving, and comes back with the next move.
- **3D button on VITURE and other glasses:** where only the glasses' own button switches 3D, the launcher's 3D button
  now says so instead of changing the view.

Found by Crr66; not yet tried on glasses.

## 1.6.32: Recentre lying down

- **The picture no longer turns upside down when you recentre lying back:** with the head on a pillow and the face
  tipped just past straight up, the top of the head points down behind you, and a recentre there put the windows upside
  down (fine only with the chin a little down). A recentre now keeps the windows' top at the top of your head, and within
  10 degrees of straight up the windows no longer land below where you look. Any glasses. Found by Zen's Afterglow;
  not yet tried on glasses.

## 1.6.31: RayNeo GT turns without tilting

- **No more tilt or pendulum when turning with a RayNeo GT:** the GT's gyro is about 20 degrees pitched against its
  accelerometer, so every turn was taken partly as a roll and the picture tilted as you turned (left one way, right
  the other). Measured on a 20 second motion recording from the GT and checked by replaying it through a head fusion
  (roll per degree of turn from -0.37 to -0.02). The GT's axes are back to 1.6.25's; 1.6.30 had them wrong. Gyro
  biases saved before are learnt again. Found by Zen's Afterglow; not yet tried on a GT.

## 1.6.30: RayNeo GT turns the right way

- **No more pendulum on the RayNeo GT:** turning the head left or right swung the picture like a pendulum, while up and
  down worked. 1.6.25 took the GT's reading with the head looking down at the phone's trackpad for a level head, so it
  took the sensor's up axis for front and read a turn as a roll. The GT's layout is now x up, y left, z back, and as it
  is known from the logs, looking down at the phone as the Space starts no longer changes it. Biases saved under the
  old layout are carried over. Found by Zen's Afterglow; not yet tried on a GT.

## 1.6.29: XREAL 1S stays connected, 3D follows VITURE glasses, clearer Lock, Pocket mode and Back

- **XREAL 1S no longer keeps restarting (Steady mode):** on a 1S with firmware 2.10, turning on Ultrawide (which Steady
  mode does) made the glasses restart and come back without it. Pocket XR turned it on again after each restart, so the
  glasses showed their logo and dropped out over and over, and as Steady mode was remembered it began again at every
  plug-in. Now, when glasses come back from a restart without Ultrawide soon after Pocket XR turned it on, Steady mode
  ends, is forgotten, and the glasses say why. Found by Steve Fenwick (Galaxy Z Fold 5).
- **3D follows VITURE glasses' own button:** in their 3D mode a VITURE Luma XR offers 3840x1080 and a 640x480 fallback,
  and Pocket XR took the 640x480 as its 2D and drew one wide picture, so each eye saw a different half. 640x480 is no
  longer taken as a picture mode, and on glasses that only their own menu switches the Space goes to side by side 3D
  when they do, and back to 2D. The launcher's 3D button says On only while each eye gets its own picture.
- **Recentre brings the launcher in front:** opened while looking up or down, the launcher stayed there after Recentre.
- **Lock reads as "Fenster fixieren" in German:** "Bildschirme sperren" sounded like the phone's lock screen. Lock only
  fixes the windows in place.
- **Pocket mode shows its way out:** the lock spot was too faint to find; it's brighter and the hint shows for a few
  seconds as Pocket mode starts.
- **The Back question has Cancel:** "Back would close YouTube" now says "might close" (YouTube goes back a page first)
  and has Cancel, Go back and Close window.
- **No white bar after closing Netflix:** with Netflix swiped away the Space goes back to full screen, without DeX's
  title bar over it.

Found by Crr66 and Steve Fenwick. Not yet tried on a 1S, a Luma XR or an S20.

## 1.6.28: recentre where you look, a simpler Curve key, 3D, no slim DeX bar

- **Recentre puts the windows where you look.** A recentre with the head less than 15 degrees up or down put the
  windows on the horizon instead, so after a small nod they landed above or below the view. Now they always land
  straight in front of you. Turn off Recenter follows head tilt to keep them on the horizon.
- **Curve acts on a tap.** Under the trackpad, Further and Closer act each time they're tapped, but Curve picked the
  window up and waited for the trackpad. Now each tap curves the window you point at a step: flat, half, full, then
  flat again. Sliding along the key still curves it by any amount.
- **"3D" instead of "Depth"** on the launcher button that turns on side-by-side 3D, in every language.
- **No slim white bar over the Space (Galaxy S20, Android 13):** DeX's title bar can be made slimmer, and a slim one
  (12 pixels) was too thin for Pocket XR's check, so the Space stayed in its window under it. The check now catches
  a bar from 8 pixels.

Found by Crr66. Not yet tried on an S20.

## 1.6.27: Netflix full screen with no title bar, Back closes it, no debug panel

- **No white title bar on Netflix full screen (Galaxy S20, Android 13):** Pocket XR opened Netflix and other apps that
  protect their video as large as the glasses' display, but still as a DeX window, and DeX puts a title bar on any
  window that isn't showing a video full screen. On Netflix's home page that bar couldn't be moved, resized or closed.
  The window is now made a true full screen one as soon as it opens, which has no title bar. The log says whether
  Android took it. Found by Crr66; not yet tried on an S20.
- **Back closes it:** the trackpad's Back now goes to an app open full screen over the Space, as the phone's Back
  does. At the app's first page it closes it, and the Space comes back. Before, Back went to the Space's windows
  behind it, so there was no way to close the app from the glasses.
- **The debug info panel is gone:** a developer readout (a block of text about head tracking, windows and the
  trackpad) that the Developer settings at the end of the trackpad's Menu could switch on. Crr66 took it for
  instructions that came and went; it isn't needed any more, so it can't be switched on by accident now.

## 1.6.26: buy me a beer on Google Play too

- **A tip through Google Play.** The "Buy me a beer" pill at the top of the trackpad's Menu was hidden in the Google
  Play version, as Play doesn't allow a link to tip outside its own payments. It is back there now as a one-time tip
  through Google Play's own payment sheet, with its price where "Ko-fi" was. A tip unlocks nothing and can be given
  again. Pocket XR from GitHub still opens Ko-fi and has no billing in it at all.

## 1.6.25: RayNeo GT the right way round

- **RayNeo GT: looking up and down no longer turns the picture.** 1.6.23 started its head tracking, but looking up
  turned the whole picture 90 degrees one way and looking down the other. Its sensor's up is its z axis, which Pocket XR
  found from gravity, but gravity can't tell front from right, and Pocket XR took the front for the right, so a nod was
  read as a roll. Its log shows the front is the sensor's x (it leans when the head looks down at the phone), so RayNeo
  glasses now start from x front, y left, z up. A layout the gravity check saved that only agrees on which way is up
  is dropped once, so the right one is used without a reset. Not yet tried on RayNeo glasses.

## 1.6.24: XREAL One Pro and One Pro+ level from the start

- **Windows no longer tilt as you turn on a One Pro or One Pro+.** These glasses' motion sensor sits steeply tilted in
  the frame, and until a level calibration was saved Pocket XR took it as level with the picture. So turning the head
  was read partly as tilting it, and the windows rolled (a Reddit user's One Pro, and gegonut's One Pro+ in Discussion
  #81). Pocket XR now starts these models from their usual tilt: the One Pro from thejoeba's saved level (pitch -30.44
  degrees, issue 30), the One Pro+ from the middle of its tester's readings (about -40). The Level card on the head
  tracking screen says which is used, and saving a level still fits it to your own pair exactly. Not yet tried on
  either model with the default.

## 1.6.23: windows that slowly drifted sideways; the RayNeo GT

- **Windows creeping sideways on XREAL glasses:** before 1.6.20, the check that reads the glasses' axes from gravity
  could turn a tested model's axes (the glasses upside down on a table, or a head lying back), and the gyro's saved bias
  was turned with them. 1.6.20 went back to the model's own axes but kept the saved bias in the turned ones, so each
  session started from a bias the wrong way round and the windows crept to one side (0.4 degrees a second on Mike's
  Aura) until the glasses next lay still. The saved bias is now turned back once, and the old pick dropped.
- **RayNeo GT (experimental):** these glasses use USB 3941:AF50, the same product as the RayNeo Air 4 Pro under another
  vendor id, and showed as "Unknown glasses" with no head tracking. Pocket XR now reads them with its RayNeo reader, and
  sends the start a second way when the glasses refuse it on their output endpoint. Not yet tried on a RayNeo GT.

## 1.6.22: a mouse clicks in Netflix full screen

- **Netflix and other protected apps full screen, with a mouse:** the Space kept the mouse captured for its own pointer,
  so over the app there was no arrow to click with unless the Pocket XR add-on's pointer was on. While such an app is
  full screen, the Space now lets go of the mouse: DeX's own arrow shows and clicks in the app, add-on or not. The
  Space takes the mouse back once the app closes. The phone's trackpad still needs the add-on's pointer there. Thanks to
  Crr66; not yet tried.

## 1.6.21: RayNeo glasses' head tracking; protected apps in front on newer phones

- **RayNeo glasses (experimental):** the RayNeo Air 4 Pro and Air 3S Pro (USB 1BBB:AF50) showed as "Unknown glasses"
  with no head tracking. Pocket XR now reads their motion over USB, as the open source RayNeo SDK by verncat describes
  it, and offers itself when they are plugged in. The first reports go into the log, so Send logs shows what they
  send. Not yet tried on RayNeo glasses.
- **Netflix and other protected apps full screen on newer phones:** where Pocket XR holds the Space in a task of its
  own (One UI 8 and later), the app opened full screen underneath it and never showed. The Space now steps behind the
  app, and comes back in front once the app closes. Seen in the log of a Galaxy Z Fold 6 on Android 17; not yet tried.

## 1.6.20: up to six PC screens and twelve windows; tracking lying back

- **Up to six PC screens at once**, up from three: the launcher's PC screen button opens the next one each time. Each
  is still its own window, its own stream and its own host on the computer, so it needs a computer that offers that
  many (Pocket XR for Windows, Mac and Linux: Screens in their settings, now up to six) and a phone that can decode
  that many videos at once.
- **Windows in the Space**, a slider in the phone's settings: how many windows the Space holds, 6 (as before) to 12,
  PC screens included.

From a Reddit user with a Galaxy S26 Ultra. Not yet tried with more than three PC screens or six windows.

- **Lying on your back:** if the Space started while you were already lying back, the glasses were far from upright and
  Pocket XR took that for glasses whose motion sensor is mounted a quarter turn off, so it read every head turn about
  the wrong axis: looking at the ceiling, turning your head left or right moved the windows with it. For glasses whose
  layout is known (the XREAL Aura and One), that check now never changes it, and a layout it changed before is not used.
  Found on Mike's Aura; the log shows the cause, the fix is checked by tests, not yet tried lying down.

## 1.6.19: Send logs says where to send them; full screen apps say they need the add-on

- **Send logs with no email app:** Android's share sheet opened with the zip but no address, so the logs could not
  reach Mike. Its title now says to send it to connect@mikehaye.com, the address is copied, and a note says so.
- **Netflix and other protected apps full screen without the add-on:** they could not be clicked and showed no
  pointer, as only the Pocket XR add-on's pointer reaches a full screen app. Each time one opens without it, a note
  now says to install the add-on and turn on its pointer, or to use DeX's touchpad on the phone.

Thanks to Crr66; not yet tried on a phone.

## 1.6.18: Pocket XR offered for first generation VITURE glasses

- **Plugging in a VITURE Pro, Luma or Luma Pro:** Android's "which app" prompt now offers Pocket XR for these glasses,
  as it already did for XREAL glasses and the VITURE Beast. Before, it listed other apps (a camera app, for one tester)
  but not Pocket XR. Thanks to Crr66; not yet tried with those glasses.

## 1.6.17: softer taps and a tap sensitivity slider

- **Taps on the glasses:** 1.6.12's first version needed firm taps. Taps now count by how suddenly they start, as in
  Pocket XR for Steam Deck 0.7.11, which Pierre Zammit tuned with recordings from his glasses: soft taps on the frame
  count, about two a second with the head still, while head movement, walking and pushes don't. A **Tap sensitivity**
  slider (25 to 300 %) sits under the switch on the head tracking screen; at high sensitivity pressing the glasses'
  buttons can count too. Every jolt is in the log with why it did or didn't count. Not yet tried on glasses with
  Android.

## 1.6.16: protected apps play full screen

- **Netflix and other apps that protect their video play full screen in the glasses:** Android never lets another app
  capture protected video, so in a Pocket XR window these apps played black, and the offer to reopen them in a DeX
  window started them again and lost your place. Now Netflix, Disney+, Prime Video, Max and Hulu open straight away
  full screen on the glasses' own display, as does any other app once Pocket XR has seen it protect its screen. The
  Space steps aside meanwhile: it stops drawing and the app has the pointer. Close the app and your windows come back
  as they were. The first time, the phone says why. Video in these apps can't follow head tracking, as Android keeps
  it out of the Space. Thanks to Crr66; not yet tried on glasses.

## 1.6.15: DeX windows over the Space can be used

- **Netflix and other protected apps in DeX:** Pocket XR opens an app that protects its picture (Netflix) in a DeX
  window over the Space, the only place its video shows. But while the Space was up, its pointer only reached its own
  windows, so that DeX window couldn't be clicked or closed. Now the DeX window gets the pointer (Pocket XR's cursor
  on the glasses) while it is open, and the Space takes it back once the window closes. Needs the Pocket XR add-on,
  which draws that cursor. Found by Crr66; not yet tried on glasses.

## 1.6.14: PC screen size

- **Screen size for each PC screen:** a new setting under each PC screen's Picture settings: Window (the window's own
  shape, as before), 1920 x 1080, 1920 x 1200 or 2560 x 1600. It sets the size the computer makes that screen at, so
  three 1920 x 1200 screens are now possible. It works where the computer makes a screen of its own (Pocket XR on
  Windows, Mac or Linux, or Apollo); otherwise the stream stays 1920 x 1080. A fixed size shows at its own shape in
  the window, with bars if the window is another shape. Asked for on Reddit. Not yet tried at 1920 x 1200 or 2560 x 1600.

## 1.6.13: protected apps in DeX on Android 13

- **Netflix and other protected apps on Android 13 (Galaxy S20):** since 1.6.8 removed the white DeX title bar by
  drawing the Space on its own layer, the DeX window Pocket XR opens for an app that protects its picture opened
  underneath that layer: the sound played, the picture stayed black and the window couldn't be closed. Now the Space
  steps back into its own window before such a window opens, so it comes in front as it did before. Until the glasses
  are plugged in again, the DeX title bar shows over the Space once more. Found by Crr66; not yet tried on an S20.
- **Netflix, Disney+, Prime Video, Max and Hulu start in Wide view:** on a screen narrower than 600 dp these apps
  show their phone layout, locked upright, so in a Pocket XR window (480 dp by default) Netflix sat in a narrow
  upright column until Wide view was pressed. Wide view (600 dp or more, where they show their tablet layout) now
  starts on for them. Turning it off for one of them is remembered. Found by Crr66; not yet tried with these apps.

## 1.6.12: taps on the glasses

- **Taps on the glasses:** tap the glasses' frame twice to recentre, three times to open or close the launcher. Pocket
  XR reads the taps from the glasses' own motion sensor, for every glasses model it tracks, and leaves out jolts from
  fast head turns and from walking. Turn it on with **Taps on the glasses** on the head tracking screen. The same as
  Pocket XR for Steam Deck 0.7.5 (asked for there by Pierre Zammit). Not yet tried with real taps on glasses.

## 1.6.11: XREAL Air 2 Ultra camera, third try

- **Air 2 Ultra hand tracking:** Sammy Santiago's 1.6.10 log showed what his Ultra's camera really sends: about 60
  frames a second, but with a different layout from the notes the reader was built on. The camera's number comes
  as 0 or 1 one byte later than the notes say, not 0x20 or 0x21, so every frame was set aside. Pocket XR now reads
  that layout, and works out the picture's byte order from the first frames: the right order gives a smooth picture,
  the wrong one zigzags. If it still doesn't track, Send logs now includes the camera's first two frames as text (a
  grey, scrambled picture of what the glasses saw, only with an Ultra and only after hand tracking ran), so the
  layout can be worked out exactly. Untested on an Ultra.

## 1.6.10: XREAL Air 2 Ultra camera, second try

- **Air 2 Ultra hand tracking:** with 1.6.9, Sammy Santiago's Ultra streamed whole frames from its grey cameras (over
  ordinary bulk transfers on his phone), but hand tracking never saw any of them: none read as the first camera at
  the place the notes give. The notes were measured on a Mac, which hands the camera's YUY2 frames over with each pair
  of bytes swapped, so on a phone the camera's number and the picture are likely one byte over. Pocket XR now reads
  frames in either order. The logs also show the first frames' telemetry and a count of frames by camera, so if this
  is not it, the next log says what the camera sends. Untested on an Ultra. Head tracking on the Ultra works (Sammy's
  log shows 1000 samples a second).

## 1.6.9: hand tracking on the XREAL Air 2 Ultra (experimental)

- **XREAL Air 2 Ultra hand tracking:** the Ultra's two grey tracking cameras show up as an ordinary USB camera, but
  they send their pictures in a way Android's own USB tools can't read (isochronous transfers), as one doubled grey
  picture labelled as colour, with each camera's picture cut into blocks and shuffled. Pocket XR now reads that kind
  of stream itself, takes one camera's pictures, puts the blocks back in order and runs hand tracking on them. How the
  pictures are laid out comes from sean9061's MIT licensed notes on the Ultra (docs/LICENSES.md). Untested: the
  project has no Ultra, so whether the hands line up with the pointer, and how well the grey picture tracks, is for
  an Ultra owner to show. Asked for by Sammy Santiago.

## 1.6.8: no DeX title bar on Android 13

- **The white DeX title bar over the Space (Galaxy S20, Android 13):** on One UI 5 DeX draws a window's title bar
  (minimise, maximise, close) inside the app's own window, not as a layer of its own. Pocket XR's check for DeX's bars
  looks for that layer, found none and kept the Space in its window, title bar and all. Now a Space whose picture
  stays a title bar's height short of the glasses' display for 1.5 seconds moves into a Presentation, which has no
  title bar. Phones where the picture is short only for a moment while DeX settles are left as before. Found in
  Crr66's log; not yet tried on an S20. A Netflix or other app window opened in DeX keeps its own title bar, as any
  DeX window does.
- **VITURE Luma XR:** head tracking with 1.6.7's first generation reader works on Crr66's Luma, with no axis switches.

## 1.6.7: VITURE Luma, second try

- **First generation VITURE glasses (the Luma, Luma Pro and Pro):** VITURE's own SDK page lists the Luma as first
  generation, and those glasses speak an older protocol than the Beast's, which is all the experimental VITURE reader
  sent until now. So a Luma XR (35CA:1131) never answered on either interface. They now get their own reader. It sends
  the start (command 0x15) to the glasses' control interface (1) and reads their head angles from the other (0). Two
  public write-ups build the start slightly differently, so when nothing comes in 3 seconds it sends the other one.
  These glasses send a finished head direction, not raw motion, so Pocket XR works out the turn and the tilt from it.
  Untested on any VITURE glasses: the project has none. Thanks to Crr66 for the logs.

## 1.6.6: hand tracking on Google Play

- **Google Play version: hand tracking starts again.** Since the Play version was first shrunk for upload, starting
  hand tracking with the Aura's camera crashed it ("no caller found on the stack"): the shrinker had renamed and
  folded away part of MediaPipe's logging library, which then could not find itself. That library is now kept as it
  is. Seen on a Google Pixel 10 Pro XL on Android 17 with 1.6.2 from Google Play; thanks to John Rapponotti for the
  crash reports. The GitHub version was never affected. Checked in the new build's shrinker map; not yet tried with
  hands on a phone.

## 1.6.5: VITURE Luma first try

- **VITURE glasses with more than one HID interface:** the experimental VITURE reader no longer tries only the first.
  When an interface sends nothing (or won't start), the next try opens the next one, and an interface that sends
  anything is kept. A VITURE Luma XR (35CA:1131) sent nothing on its first of two. Untested on a Luma: which of its
  interfaces carries its motion is not yet known. Thanks to Crr66 for the logs.

## 1.6.4: Readability

- **Readability.** A new switch in Pocket XR's Space settings, off by default, for larger text on 1080p glasses. When
  on, every window's apps lay out at 4/3 the density (a default window goes from 330 to 440 dpi, 853 x 480 to
  640 x 360 dp), so text is a third bigger and drawn with more pixels. Windows keep their size, place and pixels. It
  works on top of each app's own Text size, never narrows an app below 320 dp, and leaves Fit video windows as they
  are. Turning it off puts every window back exactly as it was. Each change is logged with every window's size and
  density before and after. Untested on glasses so far: only the unit tests have been run.

## 1.6.3: DeX cursor and notifications on Google Play

- **Google Play version: the DeX cursor and the Notifications page work without a second app.** The Pocket XR add-on
  was never on Google Play, so in the Play version "Get the add-on" led nowhere and neither could be used. The Play
  version now has the add-on's pointer service and notification access built in: turn either on from Pocket XR as
  before, and it shows what it reads and asks first. Tried on a Galaxy Z Flip 7 with XREAL Aura glasses: the pointer
  service and notification access each switched on from Pocket XR's own consent screen; the cursor was drawn and
  the listener connected.
- **GitHub version unchanged:** it still uses the separate add-on from the add-on releases.
- **The Space stays on the glasses.** Opening Pocket XR's card in the phone's Recent apps could move the Space onto the
  phone's screen, where it stayed. It now closes there and opens on the glasses again while they are plugged in.
  Not yet tried on a phone.

## 1.6.2: simpler hands, Android 15 fix

- **Hand aim calibration removed.** Pointing at dots and pinching to calibrate your hands is gone, from the Hands
  screen and from the Space, which no longer offers it the first time it sees your hands. The launcher gives that
  tile's place back to your apps. A calibration you saved with an older version is no longer used.
- **Android 15 and later:** stopping hand tracking no longer reaches the camera service from code that starts with the
  phone, which Google Play flagged as a possible crash after a restart. Hands still start, stop from their notification
  and close with Exit as before.

## 1.6.1: Immersive and swipe fixes

- **Immersive** now fills about 90 % of your view with a small margin all round, and sits at the window's own height
  rather than where your head pointed when you pressed the button. Thanks to thejoeba for the One Pro logs.
- **Scroll by swiping** works for YouTube's mini player: a swipe down on the video shrinks it, and a swipe up on the
  mini player brings it back. The finger now waits until it knows which way you're swiping, starts with room to travel,
  and keeps straight. In Immersive, YouTube shows its full screen player, which has no mini player swipe. Thanks to
  thejoeba again.

## 1.6.0: PC screens

- **PC screens:** your computer's screens in the glasses, up to three at once from a Windows PC, a Mac or a Linux
  computer on KDE Plasma (such as a Steam Deck in Desktop Mode), each as its own window in the Space. Press the new PC
  screen button beside PC VR in the launcher; each press opens the next screen. Each screen is a virtual screen of
  its own on the computer, the shape of its window, and changes shape when you resize the window. It streams with
  Moonlight's open source code, at up to 120 frames a second.
- **On the computer, just Pocket XR:** Pocket XR for Windows 0.4.0, for Mac 0.5.0 and for Steam Deck 0.6.0 stream
  their own screens to the phone, with no Apollo or Sunshine to install. On Windows, turn on "Let my phone stream this PC"; the
  phone finds the computer and pairs with a click on it. On a Mac, allow Pocket XR under Screen & System Audio Recording and
  Accessibility, which macOS only lets you do yourself; Pocket XR shows you where. On Linux it needs KDE Plasma (a
  Steam Deck in Desktop Mode). Apollo on Windows and Sunshine on a Mac or Linux still work too.
- **Works the way you'd hope:** each screen gets its own virtual display on the PC, so the PC's monitors can be off;
  it connects as soon as it opens, comes back by itself after Wi-Fi drops, wakes a sleeping PC on the same network,
  and works away from home over Tailscale. An old phone left at home can wake the PC from anywhere (PC wake relay, in
  the trackpad Menu). The PC's sound plays from one screen at a time, and the PC helper puts the PC's own sound
  device back when you're done. Back on a PC screen disconnects and shows your computers, so you can switch to
  another. The cursor reaches every edge of the picture, and the phone's and the glasses' volume buttons set how loud
  the PC's sound plays.
- **Each PC screen's settings:** where its sound plays (the glasses, the PC's own speakers, or off), the mouse (exact
  positions or moves, and a precise pointer at 40 % speed), the clipboard shared both ways with an Apollo PC, and a
  line of stats on the screen. Game controllers on the phone reach the PC as gamepads. Quality: Sharp also uses full
  colour range.
- **Keyboard:** the trackpad's keyboard has a shortcut row: Esc, Tab, Ctrl, Alt, Shift, Win, the arrows and Del.
  Bluetooth and USB keyboards go straight to the PC. The trackpad's Keyboard button now opens the phone's keyboard
  straight away, with the text field just above it.
- **Scroll by swiping** (issue 119): a per-app switch in the Menu's This window section makes scrolling drag like a
  finger, so YouTube's swipe to the mini player works. The scroll strip's touch area now matches its groove on
  Spatial Mouse on handhelds such as the Retroid Nova. Thanks to thejoeba for both.
- **PC screens keep streaming when the glasses switch between 2D and 3D**, instead of reconnecting three or four times
  as the Space reopens. If a computer connects but sends no picture, or refuses and says why (a Mac without Screen
  Recording allowed), the PC screen stops and shows what to do instead of retrying.
- **Window buttons say what they do** (issue 118): rest the pointer on one for a moment and its name shows. Thanks to
  thejoeba for asking, and for the video.
- **Immersive fills your view** (issue 118): a window far from the view's shape, such as YouTube before Fit video,
  now takes the view's shape so the app fills it. A 16:9 video keeps its own shape. Thanks to thejoeba again.
- **XREAL XBX A01 and A01+** are recognised as Air family glasses, with head tracking read from their own USB
  interface. Thanks to Pierre Zammit for the Steam Deck logs that showed where it was. Not yet tried on these glasses.
- **Cursor follows head** is now off by default.
- Tried on a Galaxy Z Flip 7 with XREAL Aura glasses, a Windows PC, an Intel MacBook Air and a Steam Deck in SteamOS
  Desktop Mode: three screens at once from Windows, two at once from the Mac and from the Deck at the windows' shapes,
  sound, reconnect, away from home, the setup from a PC with no Apollo, the Linux Flatpak installed from a download,
  mouse and keyboard on all three. Not yet tried: Apple silicon Macs, Linux desktops other than KDE Plasma on the Deck,
  NVIDIA graphics on Linux, game controllers, the precise pointer, sound from two Mac screens at once, three screens at once from the Mac or the Deck, the
  wake relay, a held stream carried on through a 2D and 3D switch, the window buttons' names, Immersive's new shape,
  other phones and glasses.

## 1.5.5: hand tracking starts only when Android allows it

- **Hand tracking now asks Android for the camera only while a Pocket XR screen is showing.** Android 15 and later
  refuse a camera service that starts from the phone booting, and Google Play flagged a path where hands could start
  that way: the phone starts, Pocket XR's glasses service starts, a screen opens on the glasses, hands start by
  themselves. Pocket XR already caught that refusal; now it doesn't ask at all unless one of its screens is on show,
  and says so in its log.
- Not tried on a phone yet.

## 1.5.4: Pocket XR turns the settings on for you

- **"Turn on with Shizuku":** some phones (a vivo X300 Ultra, for one) hide the Developer options switches that let
  apps open on the glasses. Pocket XR can now turn the same settings on itself through Shizuku, with one tap in the
  card that says the glasses copy the phone screen. Then restart the phone and plug in the glasses. Whether a phone's
  maker lets them work is up to the phone.
- **Logs that get through on every phone:** 1.5.3 found that some phones give an app none of its own log lines. Pocket
  XR now writes its lines straight into its own log file there, so Send logs to Mike has what's needed.
- Not yet tried on a phone that mirrors.

## 1.5.3: help for phones that mirror the glasses

- **Phones without Samsung DeX** that copy their screen to the glasses (mirror mode) now get the right advice. Before,
  Pocket XR told them to turn on Samsung DeX, which they don't have. Now it says the phone has to extend its screen to
  the glasses, and opens Developer options with the switches to turn on: "Force desktop mode", "Enable freeform
  windows", "Force activities to be resizable" and, if listed, "Enable desktop experience features", then a restart.
  Seen on a vivo V2562 with Android 17; whether those switches help on a vivo is not yet known. Thanks to Anton
  Kravchenko for the report and logs.
- **A log that doesn't stop after a second:** on some phones Android stopped handing Pocket XR its own log lines a
  moment after it started, so Send logs had almost nothing in it. Pocket XR now notices, reads the log another way, and
  says so in the file if Android still gives it nothing.
- The new words are in every language Pocket XR speaks; the option names stay in English, as phones name them
  differently.

## 1.5.2: Steady mode your way, and the VITURE Beast 1201

- **Screen gap in Steady mode:** choose the space between your screens, from touching to wide, in Settings straight
  after "Steady mode in 6DoF". It starts where it was. Asked for by a tester using Pocket XR on Windows.
- **Steady mode is remembered:** if you left it on, it comes back on by itself the next time your glasses connect or
  Pocket XR starts. Turning it off is remembered too.
- **VITURE Beast with USB id 35CA:1201** is now recognised as a Beast, like the 35CA:1211 Beast testers confirmed. A
  tester's Beast reported the 1201 id, so Pocket XR treated it as unknown VITURE glasses, with head tracking off. Not yet
  confirmed on a 1201 itself. Thanks to Anton Kravchenko for the logs.
- VITURE glasses show as "VITURE glasses" rather than "Unknown glasses" before a Space has opened on them.
- The new words are translated into every language Pocket XR speaks; the translations were not checked by native
  speakers.
- None of this has been tried with glasses yet.

### Ready for 16 KB phones

- **Pocket XR now runs on phones that use 16 KB memory pages**, which newer Android phones are moving to and Google
  Play requires. Three of its native libraries (the frame timing helper, the PC VR bridge and ALVR's client library)
  were built for 4 KB pages only; all of them are now built for both.
- Nothing else changes: the PC VR library is the same ALVR build (21.0.0-dev14) as before, rebuilt with the new page
  size.

## 1.5.1: the tour in your language

- **The tour now speaks every language Pocket XR does:** Korean, Japanese, Chinese (simplified and traditional),
  Spanish, Portuguese (Brazil), French, German, Italian and Russian, as well as English. In 1.5.0 its steps were in
  English everywhere.
- It uses the same words as the rest of the app in each language (the Space, the trackpad, Recentre, Steady mode).
- The translations are new and were not checked by native speakers. If a line reads oddly in your language, tell me in
  an issue or a discussion.

## 1.5.0: a tour of Pocket XR

- **A two-minute tour**, shown once when you first open Pocket XR. Nine short steps, each with a moving picture: what
  Pocket XR is, getting set up, the trackpad, three-finger swipes, moving and resizing windows, Recentre, 3D and Steady
  mode, other ways to control it, and what to do next. Skip, Back and Next are on every step.
- **A live setup checklist** in the tour: whether your glasses are connected, where Shizuku stands (not installed, not
  running, not allowed yet, or ready) with one button for the next thing to do, and the optional add-on. Nothing waits
  for any of it; the last step lists what is still open, and if your glasses are connected with no Space on them it has
  an "Open the Space" button instead of saying you are set.
- **A practice pad**: move your own finger and the dot moves, tap to click, two fingers to scroll, before you try it in
  the glasses.
- The tour says what is known for your glasses: tested by the project, confirmed by community testers, early, or not on
  the list yet, and which of 3D, Steady mode and hand tracking they have.
- **Open it again any time**: "Tour of Pocket XR" in the trackpad's Menu under Help and more, and at the top of the
  settings list in Pocket XR Settings. "How to use the trackpad" is still there beside it.
- **If you already use Pocket XR**, the tour never opens by itself. The trackpad offers it once ("Take the tour" or
  "Not now") and then leaves you alone.
- It works with TalkBack (every picture is described, and setup states are read out as they change) and with Android's
  "Remove animations" (the pictures become stills).
- The Flip's cover screen keeps the short gesture cards; the tour is for the main screen.
- The tour's text is in English for now in every language. Translations for Korean, Japanese, Chinese (simplified and
  traditional), Spanish, Portuguese, French, German, Italian and Russian are still to come.

## 1.4.7: back in 3D after a quick replug

- Unplug your glasses and plug them straight back in, and Pocket XR now switches them back to 3D. Before, a replug
  within about 10 seconds could leave them in 2D until the next one.
- When hand tracking can't find the glasses' camera, the log now lists the USB features the glasses offer, so camera
  problems are quicker to track down.
- **XREAL Aura on firmware 16.1.04:** that firmware turns the glasses' camera off for phones, so hand tracking can't
  work there. The Hands screen now says so plainly. Everything else works. If you use hand tracking, hold off on
  updating your Aura for now.

## 1.4.6: scroll your screens with your head

- **Head scroll**, in the Menu under Space (off until you turn it on). In Steady mode and Smooth Follow, turn your
  head a little left or right and hold it there: your screens slide that way, faster the further you turn. Look back
  to the middle to stop. Reading the window in front never scrolls, looking down at your phone doesn't either, and the
  row stops when its last window reaches the middle. Recenter works as before.
- In Smooth Follow, with Head scroll on, the screens follow your head a little more slowly, so a small turn has time to
  scroll them before they catch up.

## 1.4.5: take your layouts to the Steam Deck

- **Share layouts and Import layouts**, under Window presets in the Menu. Share layouts saves your window presets to
  one small file (with the share sheet, and a copy in Downloads). Import layouts reads a file from Pocket XR on
  another phone or from [Pocket XR for Steam Deck](https://github.com/pocket-xr/pocket-xr-deck), so your windows come
  back in the same places, sizes and curves. Each window finds the same app by name; apps that aren't on this phone
  are left out, and Pocket XR says which.

## 1.4.4: Pocket XR in your language

- **Pocket XR now speaks 11 languages:** English, Korean, Japanese, Chinese (simplified and traditional), Spanish,
  Portuguese (Brazil), French, German, Italian and Russian. It follows your phone's language. On Android 13 and newer
  you can also pick a language for Pocket XR alone, in Android's settings for the app (App language).
- Korean, Japanese and Chinese text uses your phone's own font, on the phone and on the glasses.
- The add-on (1.2) speaks the same languages.
- The translations are new. If something reads oddly in your language, tell me in an issue or a discussion.

## 1.4.3: PC VR from Steady mode, and no more upside down

- **PC VR from Steady mode.** Opening PC VR in Steady mode showed SteamVR as two pictures side by side, because Steady
  mode's wide screen shows the game's two eyes as one flat picture. Now Pocket XR leaves Steady mode first, waits for
  the glasses to switch to 3D, then opens PC VR, and turns Steady mode back on when you leave PC VR. Other OpenXR games
  start from their own apps, so there the glasses say to turn Steady mode off first.
- **Plugging in gives you the normal Space again.** The glasses could come up in 2D and in their own anchor mode, so the
  Space was flat and held by the glasses instead of following your head. When the glasses were slow to switch,
  Pocket XR took it as a no and stopped asking for 3D and follow mode, even after you plugged them in again. Now each
  plug-in, and each new connection to the glasses, asks again as needed (never in Steady mode).
- **Steady mode is never upside down.** If the glasses lay upside down when they reconnected, the wide screen could
  come back upside down until you pressed Recentre. It now only takes which way you face, not how the glasses are tilted.

## 1.4.2: Steady mode comes back after unplugging

- **Steady mode survives a replug.** Unplugging the glasses in Steady mode and plugging them back in used to bring
  you back to the normal Space in 2D, with Spatial Anchor off: Pocket XR asked the glasses for 3D and follow mode
  again, which took them out of Ultrawide, and then took that for you pressing the glasses' button twice. Now it
  leaves 3D and follow alone while Steady mode is on, and puts Steady mode back, in 6DoF where it was.

## 1.4.1: Steady mode in 6DoF for the XREAL One series with the Eye (help wanted)

- **XREAL One, One Pro, One Pro+ and 1S with the XREAL Eye** now get **Steady mode in 6DoF** too. With the Eye on,
  Steady mode sets up the wide screen as usual, then the glasses say to turn on 6DoF in their own menu (Spatial
  Display). The screen should then stay put as you lean in and walk around. Pocket XR can't switch the One's 6DoF on
  by itself yet, so for now that one step is yours. When you leave Steady mode, the glasses remind you to turn it off.
- **Help wanted:** we don't have a One with an Eye. If you do, please try it and send a Glasses report and your
  logs (Send logs) with what you saw. The report now says whether the Eye was seen. With your logs we can make 6DoF
  turn on by itself, as it does on the Aura.

## 1.4.0: Steady mode in 6DoF on the XREAL Aura

- **Lean in and walk around your windows.** On the XREAL Aura, Steady mode now holds the wide screen in place in the
  room as you move, not only as you turn (6DoF). Lean in to read, step to the side, and the windows stay where they
  are. The Aura's own Spatial Anchor does the tracking with its cameras; Pocket XR turns it on with Steady mode and off
  again when you leave. It's on by default. To get the 3DoF Steady mode back, turn off **Steady mode in 6DoF** in
  Settings. It needs 2D, so Steady mode stays flat as before.
- **Steady mode no longer turns off Spatial Anchor behind your back.** Turning on Ultrawide in the glasses' own menu
  used to switch Spatial Anchor off as the Space opened again.
- **For developers:** the start of 6DoF head tracking for glasses that give a head position: Space locked (6DoF)
  turns on while one is live, OpenXR games get the position, and debug builds have a scripted head path for testing.
  The plan, per glasses, is in docs/6DOF-PLAN.md. Pocket XR's changes to Monado are now in the repository as a patch.

## 1.3.4: fewer doubled-up controls

- **One place for each Space control.** Thanks to the tester who said there are "multiple ways to do the same thing".
  Tracking mode, Snap windows and Cursor follows head are now only in the Control Center on the glasses, not in the
  phone's Menu as well. Arrange and window presets stay in both, since they're handy from the phone.

## 1.3.3: keep your settings, window shapes, and a steadier Steady mode

- **Save and restore your settings.** In the trackpad's Menu, under Help and more: **Save settings to a file** and
  **Restore settings from a file**. Your layouts, presets, glasses, hands, trackpad and Joy-Con settings in one file,
  so you can move to the Google Play version (which needs an uninstall) or a new phone without setting everything up
  again. Thanks to the tester who asked. The PC helper's pairing stays on the phone; pairing again is one tap.
- **Window shapes.** A new Shape row under This window in the Menu gives the window you're using a common shape in one
  tap: 16:9, 3:2, 4:3, 1:1 or 9:16 (phone). It keeps about the same size, so it doesn't jump bigger or smaller.
- **Steady mode windows keep a screen's shape.** Going into Steady mode, a window no longer stretches across the whole
  Ultrawide view: none is wider than 16:9, and each stays centred in its place. Thanks to the tester who said they
  were "super wide".
- **Ultrawide comes back by itself.** Pressing the glasses' button twice by accident left Ultrawide and broke Steady
  mode. Now Pocket XR puts Ultrawide back. Press it twice again within 30 seconds and Steady mode ends properly, with
  3D and your windows as they were.

## 1.3.2: Record keeps going, really

- **Record keeps going** when you turn Steady mode on or off and when you open or leave PC VR, in one video with PC VR
  in it. 1.3.1 tried, but on the Galaxy Z Flip 7 the phone's graphics driver kept the video encoder reserved for the
  Space that had closed, so the new one couldn't continue it. Now the recording has its own connection to the encoder
  for the whole video, and each part of Pocket XR that draws gets a fresh input of its own.

## 1.3.1: PC VR opens

- **PC VR opens.** In 1.3.0 tapping PC VR closed Pocket XR: the release was missing the Wi-Fi permission PC VR uses to
  find your PC. It's in now, and Pocket XR no longer closes if that permission is ever missing.
- **Record keeps going** when you turn Steady mode on or off and when you open or leave PC VR (fixed for real in 1.3.2).

## 1.3.0: PC VR

- **PC VR.** Play SteamVR games from your Windows PC on your glasses. Tap **PC VR**, the first button in the Space's
  launcher, and the Space fades into SteamVR Home. The picture streams over Wi-Fi and Pocket XR draws it with the
  Space's own head tracking, so there is no second app to install on the phone. A small dot on the button shows how
  your PC is: green when SteamVR is ready, amber while it starts. To go back to your Space, hold Home or Capture on a
  Joy-Con for 2 seconds, or tap "Back to your Space" on the phone.
- **The Pocket XR PC helper.** A small Windows app, on the
  [PC helper releases](https://github.com/pocket-xr/pocket-xr/releases?q=pc-helper&expanded=true). Unzip it and run
  PocketXrPcHelper.exe once. It installs the PC side of the stream (ALVR's streamer, the version Pocket XR speaks),
  sets it up with SteamVR, asks once to let SteamVR through Windows Firewall, and starts with Windows. After that, tap
  PC VR on your glasses and the helper starts SteamVR for you. The first time, the PC asks whether your phone may
  start SteamVR. You need Steam and SteamVR on the PC. The helper isn't code signed yet, so Windows may say it
  protected your PC: choose More info, then Run anyway.
- **Joy-Cons as your controllers.** Pair Nintendo Switch Joy-Cons with the phone and they are your two hands in
  SteamVR, with sticks, buttons and triggers. Press Home to recentre.
- **Your hands as controllers**, on glasses with a camera (the XREAL Aura): point to aim and pinch to pull the trigger.
  A Joy-Con you pick up takes over from that hand.
- **A loading scene** while the PC connects, a quiet pause screen if the stream stops, and the sound plays on the phone
  or whatever it is connected to.
- **Help make it great.** PC VR is tested on the XREAL Aura with a Galaxy Z Flip 7 and a Windows 11 PC. Every other
  combination of glasses, phone, PC and Wi-Fi needs testers: please share how it runs in GitHub Discussions.
- **For developers:** Pocket XR also runs as an OpenXR runtime for Android OpenXR apps (Monado, docs/OPENXR.md).

## 1.2.13: XREAL One Pro+ head tracking the right way up

- **XREAL One Pro+ head tracking the right way up.** Thanks to gegonut in GitHub Discussion #81 for the report: on a One
  Pro+ looking straight ahead showed as looking straight up, and a recentre put every window straight down. Pocket XR
  now knows the One Pro+ by its name, its display's EDID and its USB id, and treats it as a One Pro. Its Send logs
  showed the One's sensor axes are right for it and the head read about 40 degrees up when level, a tilt between the
  sensor and the optics: the level calibration on the head tracking screen now takes up to 50 degrees of pitch (it was
  40) so it can correct that, and the log now says why the glasses' own calibration gave no tilt. As a safety net on
  any glasses, when the glasses first sit still and on each recentre, Pocket XR checks which way gravity reads. If
  it's a quarter or half turn off the axes in use, it picks the axes that match, saves them and logs it, so wrong axes
  fix themselves. Glasses lying still on a table at the start are left alone. The Glasses report now says the model,
  what it was told from (the display's name and EDID product, and the USB ids), the axes in use and why, and gravity
  at the last rest.
- **Recenter puts the windows where you look, up or down.** Thanks to gegonut again: the logs from Discussion #81 showed
  his head really was about 40 degrees up for 20 minutes of videos, and each recenter kept the windows on the horizon,
  40 degrees below his view. Lots of people watch lying back or looking down, so now a recenter with your head more
  than 15 degrees up or down puts the front window in the middle of your view, facing you and level with it. Nearer
  level, recenter works as before. It applies to Home hold, the Recenter button and every other recenter, and works
  with Body Anchor, Smooth Follow and Steady mode. A new switch in Settings, Recenter follows head tilt, is on by
  default; turn it off to keep the windows on the horizon.

## 1.2.12: VITURE Beast tracking by default, and a mouse on Spatial Mouse

Thanks to the tester in GitHub Discussion #24 for confirming 1.2.10 on the VITURE Beast and for the two things left to
fix.

- **VITURE head tracking is on by default on the Beast.** No more turning it on at first. Other VITURE models still
  start with it off. If you turn it off on the Beast, it stays off.
- **Beast tracking comes back after a replug.** Android drops Pocket XR's USB access to the glasses when they are
  unplugged, and the access prompt could come up out of sight while the Space opened, so tracking waited until the
  switch was flipped again. Now Android offers to open Pocket XR when the Beast is plugged in, and its OK gives the
  access back (tick Always and it won't ask again). If a prompt is still missed, it is asked again when the Space or the
  head tracking screen opens.
- **The switch is called VITURE head tracking on the Beast.** It keeps Experimental in its name on other VITURE models.
  With it off on the Beast, the status says it's turned off instead of saying VITURE isn't supported.
- **A mouse works on Spatial Mouse.** With the trackpad left on Spatial Mouse, the phone's aim took the pointer back
  on every move, so a Bluetooth mouse looked dead. Now the mouse wins: while it's moving, it moves the pointer the
  same as on the other trackpad pages, and clicks land where it points. About a second and a half after it stops, the
  phone aims again from where the pointer is, with no jump back. Your settings stay as they were.

## 1.2.11: Record works on the Flip7

- **Record works on the Galaxy Z Flip7.** Tapping Record in the Menu did nothing there: the recording stopped a tenth of
  a second after it started and nothing was saved. Pocket XR asked the phone's graphics for a video surface that didn't
  match the Space's own, and the Flip7 refuses that. It now picks one that matches. If a recording still can't start,
  the glasses say so instead of saying nothing.

## 1.2.10: VITURE tracking comes back

Thanks to the tester in GitHub Discussion #24 for a second round of VITURE Beast logs, the motion recording and the
steps that brought tracking back.

- **VITURE head tracking comes back.** Turning Experimental VITURE head tracking off and on, unplugging and plugging the
  glasses back in, and the Space restarting all bring tracking back without a force stop. The glasses kept an answer
  waiting after each stop and took no new start until it was read; Pocket XR now reads it first. It also closes and
  releases the glasses cleanly when tracking stops.
- **The USB prompt asks again.** It shows for each plug-in and each time you turn the switch on, if Pocket XR doesn't
  have access, and asks for the glasses, not the VITURE Microphone they also show as.
- **The axis switches apply at once.** Flip up and down and Swap turn and tilt change the view straight away, without
  restarting tracking.
- **VITURE Beast starts the right way up.** Its sensor axis layout starts at x right, y down, z front with both switches
  off. That is the same as the setup that worked for the tester (Swap turn and tilt on with x right, y front, z up). A
  layout you already picked is kept.
- **Launcher icons in one shape.** Every app icon is drawn in your phone's own icon shape. Icon pack and older icons fill
  that shape too, instead of sitting in a white circle, and stay as sharp as before.

## 1.2.9: The right testers group

- **The testers card's Join button opens the right group.** It went to a Google Group that didn't exist. It now opens
  the Pocket XR testers group, so you can join and then take the Play invite.

## 1.2.8: VITURE glasses, a first step

Thanks to the tester in GitHub Discussion #24 for VITURE Beast logs and a clear report.

- **VITURE glasses say so plainly.** Head tracking isn't supported yet on VITURE glasses, and the head tracking screen
  now says that instead of blaming a missing USB network. The Space works head locked.
- **Experimental VITURE head tracking.** Off by default, on the head tracking screen. It's untested on VITURE glasses, so
  your model may not answer. If the view moves the wrong way, try Flip up and down or Swap turn and tilt.
- **Record motion for 20 seconds.** On the head tracking screen, for glasses that aren't XREAL's. It saves what the
  glasses' motion sensor sends, and Send logs takes it along, so support for them can be added.
- **Send logs lists every glasses device.** Not only XREAL's: the USB IDs, interfaces, report descriptors and the display
  modes Android reports.
- **No more two copies in 32:9.** On glasses other than XREAL's, the wide 3840 x 1080 mode is one wide screen in 2D, and
  side by side only with 3D on.
- **The Depth button tells you what to do.** On glasses Pocket XR can't switch to 3D itself, it says "Turn on 3D in your
  glasses menu first" on the glasses.
- **Smoother launcher icons.** Icon edges are smooth with any icon pack, drawn at the glasses' own pixel size.

## 1.2.7: Text size for the window you clicked

- **Help Pocket XR get on Google Play.** The trackpad's Menu has a card asking you to join the Play testers. Tap Join
  for the testers group, then Open Play invite. Installing from Play means uninstalling this copy first, and that resets
  your Pocket XR settings. Not now hides the card for 7 days. I already joined hides it for good. The Play version
  doesn't show it.
- **Text size shows for the window you clicked.** The Menu's This window now keeps up with the window you focus, by
  trackpad, mouse, pinch or gaze, even while the Menu is open. The window keeps its focus when the glasses switch
  between 2D and 3D, and a window you just opened has it too. The same goes for Side by side 3D and the Game
  controller. Thanks to John Davis for the report.
- **Text size waits for the window.** After you tap smaller, larger or the reset, the three keys dim and say Resizing
  until the window in the glasses has redrawn at the new size, 3 seconds at most. Taps while they're dimmed are ignored,
  so quick taps no longer pile up and keep reloading the window long after you stop.

## 1.2.6: a lighter Menu

- **A tidier Menu.** The trackpad's Menu is about half as long. The things used every session are tiles at the top:
  Steady mode, Pocket mode, Game keys, Open Control Center, Record, Phone home and Pocket XR Settings. Unlock phone
  joins them while the phone is locked.
- **This window.** Text size and Side by side 3D for the window you are using sit together under This window, right
  under the tiles.
- **Sections.** The Space (tracking, Lock screens, Arrange and presets) is open. Trackpad and controls, Windows and
  glasses, and Help and more start closed: tap a heading to open it, and the Menu remembers. Exit Pocket XR stays last.
- **Only what you can use.** Rows that need the Space, such as Pocket mode, Record and Arrange, show while it's open,
  and greyed out rows are gone. Every setting keeps its value.
- **Ko-fi in Pocket XR blue.** The Buy me a beer pill uses the same blue as the window glow, softly.

## 1.2.5: a smoother hand cursor

- **Smoother hand cursor.** The dot follows your hand closely and glides on every refresh, with no sticking and hopping
  on slow moves. It steadies while you pinch, so a click lands where you aimed.
- **Cooler while you wear the glasses.** Head tracking uses about a third less of the phone's processor, with the same
  steady picture.

## 1.2.4: the game controller

- **Game controller.** The trackpad's Menu has a Game controller with a stick and buttons on the phone: L2, L1 and Select
  over a left stick, and Start, R1 and R2 over a right stick and A, B, X and Y. Tap the row to go from Off to Gamepad to
  Touch.
- **Gamepad.** Games see the phone as a real game controller, so they use their own controller support. It needs
  Shizuku. Click the game's window first if it doesn't answer.
- **Touch.** For games that only have on-screen controls. Aim the dot at the game's own button and hold the matching
  control on the phone for a second to set it, once for each game. Then the stick and buttons press the game's own
  controls, several at once. The Menu can set the spots again or clear them.
- **Side by side 3D switches to 3D for you.** Turning on Side by side 3D with the glasses in 2D now switches them to 3D,
  once, when you turn it on.
- **2D while moving.** A new option under Side by side 3D, off by default. Side by side videos show flat while your head
  or the cursor moves, and go back to 3D when you're still.

## 1.2.3: pocket mode, game keys and text size

- **Pocket mode.** The trackpad's Menu has Pocket mode for walking around with the phone in your pocket. The phone's
  screen goes black at its lowest brightness and blocks touches, while the glasses keep running. Hold the lock to leave.
- **Game keys.** Turn on Game keys in the Menu for two sets of keys next to the trackpad: Q W E, A S D, Shift, Ctrl and
  Tab on the left, and 1 to 4, R, F, Esc and Space on the right. They send real key presses, so a key you hold stays held
  in a game. Tap Done to put the window keys back.
- **Text size for each app.** Focus a window and use Text size in the Menu to make its text smaller or larger, from
  40 % to 130 %. Smaller fits more on the window, such as a browser's desktop layout. It's remembered for each app.
- **Side by side 3D.** For a video split into two halves, turn on Side by side 3D in the Menu. Each eye sees its half,
  so the video looks 3D with the glasses in 3D. It's remembered for each app.
- **Open Control Center from the Menu.** On phones that keep three finger swipes for themselves, such as OnePlus, the
  Menu now opens the Control Center. The tutorial says what to use instead of the swipes.
- **Resizing is easier to find.** Rest the dot on a window's corner handle and hold a finger still: the dot fills up,
  then you can drag. The tutorial now says how.
- **Scroll the windows with a mouse.** With the cursor off the windows, the mouse wheel and a two finger swipe up or down
  now slide the row of windows round, as a sideways swipe already did.
- **Air glasses: level horizon.** On the Air, Air 2, Air 2 Pro and Air 2 Ultra, gravity was never used, so the horizon
  could sit in the floor and drift, and Recentre couldn't level it. This is fixed. We don't have Air glasses to test
  on, so please tell us how it works for you.
- **Air glasses: display mode (untested).** With Air glasses plugged in, the Menu has an Air display mode switch, off by
  default. Turned on, it shows the glasses' mode and switches between 2D and 3D side by side. It has never been tried
  on Air glasses, so please open an issue if it doesn't work.
- **Fixes.** The launcher's Search apps opens the keyboard without a tap. The Menu shows Sideways trackpad direction only
  on the sideways trackpad, the one it changes.

## 1.2.2: the window glow

- **Turn down the window glow.** Spatial windows in Settings has a new Window glow slider for the blue glow round the
  window you are using. Slide it lower for a softer glow, or all the way down to turn it off. It changes the Space at
  once, and it starts at 100 %, so the glow looks as before unless you change it.
- **Pick the glow's colour.** Next to the slider, Glow colour has swatches for blue, white, purple, pink, green, amber
  and red, plus Custom, which opens a hue slider and a colour slider for any bright colour you like. The colour and
  the slider work together and change the Space at once. Blue stays the default, and Reset puts both back.

## 1.2.1: the add-on during setup

- **New users hear about the add-on.** The free Pocket XR add-on now has its own page in the first-run tutorial, and
  the Glasses setup check's All set screen shows it as the next step.
- **One tap to install it.** The Install add-on button downloads the newest add-on and opens Android's install prompt.
  If Android asks, Allow installs opens "Install unknown apps", and the install carries on when you come back. If the
  download fails, it says why and offers the add-on's release page.
- **Already have it?** If the add-on is installed, the button opens its notification access setting instead.

## 1.2.0: Steady mode

- **Steady mode.** A new button on the trackpad and in the launcher gives you the stillest picture Pocket XR has had.
  One tap puts your glasses in Ultrawide at their largest screen size, and the glasses hold one wide flat canvas
  themselves. Your windows move and resize to fill it side by side, so nothing is cut off. Tap again
  for 3D, and your windows go back exactly where you had them. There's no depth in Steady mode.
  Tested on the XREAL Aura. It should work on the One, One Pro and 1S too, but hasn't been tried on them yet, so please
  open an issue on GitHub if it doesn't, and we'll get it working.
- **Steadier on the Aura.** Pocket XR now turns Spatial Anchor off for you. It was fighting head tracking, and with it off
  the Space is far steadier, with your windows all around you.
- **Pocket XR leaves your glasses' mode alone.** It asks for 3D when you plug in, and asks again if the glasses drop it
  straight away. After that, 3D, 2D and Ultrawide are your choice.
- **Four apps pinned to start with.** The launcher's top row now starts with four apps, so it's clear what the row is for.
  You can change them or remove them.
- **The Glasses setup check knows the Aura.** It no longer asks you to change settings Pocket XR now sets, and it tells you
  to leave Steady mode before it starts measuring.
- **A crash can't leave the glasses stuck.** If the app dies while the glasses are holding the picture, the next start
  clears it.

## 1.1.17: a real mouse in the Space

- **A real mouse works in the Space.** Asked by tester John Davis. Before this, a Bluetooth or USB mouse did nothing
  in the Space: Android drew its own arrow, the Space ignored it, and on the phone a click on the trackpad counted as
  a finger's tap. Now a mouse connected to the phone or a Beam Pro moves Pocket XR's own pointer, the way the
  trackpad does. Left click clicks, right click is the app's long press (the trackpad's two finger tap), and the
  wheel scrolls the window under the pointer. Click and drag on a window's edge to move it, or on the blue handle to
  resize it; with Lock screens on, neither moves. The mouse's Back button is Back. While the Space is up I capture
  the mouse, so Android's arrow is hidden and can't wander off to another screen; when the Space closes, or you leave
  Pocket XR, the mouse goes back to Android. The trackpad's cursor speed sets the mouse's speed too. The
  trackpad and Spatial Mouse work as before.
- **With Cursor follows head off, the mouse's pointer stays where you put it.** On glasses with a camera, your hands
  on the keyboard were taken for hand input: a hand cursor took over from the mouse's pointer and partly turned with
  your head, so looking at another window seemed to move the pointer there, and a stray pinch could click that
  window and take your typing. Now, while a mouse is in use and Cursor follows head is off, hand cursors and pinches
  are set aside: only the mouse or the trackpad moves the pointer, and your keys stay with the window you clicked.
  Turn Cursor follows head on, or disconnect the mouse, and hands work as before.

## 1.1.16: a glasses setup check, Lock screens, and Send logs keeps Bluetooth names private

Reported by tester John Davis (his report was not posted on GitHub, so there is no issue to link).

- **Lock screens.** A Lock button sits at the end of the window keys on the open phone (Move, Resize, Further,
  Closer, Curve, Lock), and a "Lock screens" switch is in the Menu, which is also how the cover screen reaches it.
  While it is on, no window moves or resizes: press and hold, dragging by the edge, the resize handle, the window
  keys, a two hand stretch, Reset, Arrange and Adjust all: none of them shift a window. The blue resize
  handle is hidden, and a small lock shows at a window's corner instead, so it is clear why the window won't move.
  Clicks, scrolls, zooms and typing still reach the apps, and Close, Back, Refresh, Switch app, Wide view and Fit
  video still work. The setting is kept after Pocket XR or the phone restarts. The Lock button is 48 dp or larger
  and a screen reader reads it as a switch with its state.
- **The resize handle no longer covers app buttons.** The blue handle at a window's bottom right now catches the
  pointer only outside the window and on its very edge (0.3 degrees in), where before it took a block about 12 % of
  the window inside the corner, over the app. Hovering over it does nothing. A resize starts only after the handle
  is held for 150 ms and dragged at least 1 degree; a plain click or a long press there without a drag goes to the
  app, at the window's edge. A long press inside a window never resizes it.
- **Compose in Gmail and Outlook stays in the window.** These apps open the email editor as a new screen in a task
  of its own, started in a way Android does not tie to the window it came from, so Android put it on the phone's
  screen, where the phone last had focus. Pocket XR cannot choose the display for a screen another app starts, so
  for 6 seconds after a press in a window it watches the phone's screen, and a new screen of that same app that
  shows up there is moved back onto the window's display (as `am display move-stack` does, through Shizuku). Screens
  that were already open on the phone, and other apps, are never moved.
  Where Android still gets in the way: the editor can flash on the phone for a moment before it moves, since Android
  shows it there first. Without Shizuku running there is no way to move it, so it stays on the phone. If Android
  refuses the move, or sends the screen back to the phone, Pocket XR leaves it there rather than fight Android, and
  writes why in its log.

From [the testers issue](https://github.com/pocket-xr/pocket-xr/issues/12): on an XREAL 1S plugged into a Beam Pro,
windows turned faster than the room and were cut off past a certain angle. thejoeba spotted the cause: the glasses' own
Anchor or Follow setting.

- **Glasses setup check.** The first time a new glasses model connects, Pocket XR opens one short screen with only the
  steps those glasses need, then a 10 second check: turn your head left and right, and say whether the windows stayed
  put. Pocket XR measures its own head pose during the turn, so a yes with no real turn does not count. If the check
  fails, it names the one setting to change: Anchor mode on the glasses, their Stabilizer, XREAL's own software on the
  host, or Pocket XR's own Smooth Follow. It can be skipped, and once it passes it never comes up by itself again. It is
  also in Pocket XR Settings and the trackpad's Menu as "Glasses setup check", at any time. Buttons are 52 dp tall and a
  screen reader reads them as buttons, and reads the countdown and the result.
- **Steps for each model, in XREAL's words.** One, One Pro and 1S: press X on the glasses once and pick Follow mode, not
  Anchor; press X twice to open the menu and turn Stabilizer off under Spatial Screen (under Display on older
  firmware). The Air family, the Aura and glasses Pocket XR does not know get no steps for the glasses, since they have
  nothing to set. The One series is now also recognised by its USB product when its name says nothing.
- **Beam Pro and XREAL's apps.** On a Beam Pro the check says plainly that XREAL's spatial view also turns the picture
  with your head and should be closed before opening the Space, and that the Beam Pro may put One series glasses back in
  Anchor. On a phone with XREAL's app installed, it names the app and says it does no harm while closed, but to close it
  from Recents if it is open.
- The first run tutorial no longer starts with the glasses page; the check opens after it instead. The Anchor card
  (glasses that may be in Anchor mode) opens the check, and no longer shows once the check has passed.
- README: per model setup steps and a "Windows drift or get cut off" item. The Glasses report issue form says the same.

Privacy and John's Android 11 phone:

- **Send logs keeps Bluetooth names private.** "Send logs to Mike" already took out the names of the phone's paired
  devices. It now also takes out names it finds in the logs by their shape: "device name:", alias=, "connected to ...",
  and the device list and Name lines Android prints for Bluetooth, and it scrubs about.txt too. Each device becomes
  `<bt-device-1>`, `<bt-device-2>` and so on, the same marker in every file of the zip, so a log can still show that the
  same headset dropped twice without saying whose headset it is.
- **John's Android 11 head tracking fix, written up.** Since 1.1.9, head tracking and the control link also try the
  glasses at 169.254.1.1 on their second USB link when no network reaches 169.254.2.1, as on John's Galaxy S20 FE, and
  the "No route" line names the interface's addresses. What was found and what to check next is now in
  [docs/findings-john-s20fe-android11.md](docs/findings-john-s20fe-android11.md).

## 1.1.15: updates show up on their own, the beer row moves to the Menu

- New versions are easier to find. Pocket XR checks GitHub Releases when it starts and every 12 hours in the
  background, instead of only when Pocket XR Settings opens. Before, the check almost never ran: the app's icon opens
  the trackpad, and the check and its card lived only on the Settings screen behind the Menu.
- A newer version shows as "Update available: x.y.z" across the top of the trackpad and of Pocket XR Settings, with
  Update and Later buttons. It also shows as the first line of the trackpad's Menu and as a line on the glasses'
  Control Center. Later hides it until the next version. Update downloads it as before.
- One notification per new version, "Pocket XR x.y.z is ready", which opens the trackpad with the banner. On Android 13
  and later, Pocket XR asks once to allow notifications, when it first finds an update. If you say no, the banner is
  still there.
- "Check for updates" and the installed version are now at the top of Pocket XR Settings, not at the end of the list.
- The Google Play version is unchanged: it never checks GitHub and shows none of this.
- "Buy me a beer" moved from the bottom of Pocket XR Settings to the top of the trackpad's Menu. It is now one slim
  row with a small beer mug that opens Mike's Ko-fi page in the browser, with "Update available" right under it when
  there is one. The card in Settings is gone. The Google Play version still leaves it out.
- "Hands on the NPU" in the Developer card now applies right away. Before, turning it off only took effect the next
  time hand tracking started, which in a long session never happened, so the NPU kept running. Off now means no NPU
  work at all from the next camera frame. On builds the NPU models in the background while tracking carries on, so
  switching either way never pauses tracking.
- The hand tracking log no longer looks like the glasses camera restarts every 30 seconds. Its repeated camera line
  now says "Camera still open" with how long the stream has run, and the Tracking line says NPU when the NPU did the
  work instead of CPU.

## 1.1.14: NPU hand tracking is back on Exynos phones

- Hand tracking runs on the NPU again on phones with the Exynos 2500, like the Galaxy Z Flip 7. The 1.1.13 download
  left out the hand models built for that chip, so hands ran on the GPU or CPU there, slower and using more battery.
  This version puts them back. Other phones and the Google Play version are unchanged.

## 1.1.13: a Head tracking switch, Send logs to Mike

- A small "Buy me a beer" card at the bottom of Pocket XR Settings opens Mike's Ko-fi page in the browser. It's never
  required, and nothing pops up or reminds you. The Google Play build leaves it out.
- A Head tracking switch in Settings. Off, Pocket XR stops reading the glasses' motion sensor and windows stay in front
  of you and turn with your head; on, they stay put as you turn. The choice is kept.
- "Send logs to Mike" in Settings and on the head tracking diagnostics screen. It puts Pocket XR's own logs, the head
  tracking diagnostics, the app version, your phone model, Android version and glasses into one zip and opens an email
  to connect@mikehaye.com with it attached, for you to add a few words to and send. Email addresses, account names,
  Wi-Fi names, Bluetooth device names, MAC addresses and IP addresses (other than the glasses' own link) are taken out
  first. Nothing is sent until you tap send in your email app.

## 1.1.12: head tracking on XREAL Air glasses, ready for Google Play

- Head tracking (Body Anchor, 3DoF) now works on the XREAL Air, Air 2, Air 2 Pro and Air 2 Ultra. These models send
  their motion sensor over USB HID, not over the USB network the One family uses, so before this version Body Anchor
  still said 3DoF but the Space stayed head locked and windows turned with your head. Pocket XR now reads their sensor
  directly, and Android asks once for USB access when the glasses are plugged in. (Not yet tested by the project on
  these glasses.)
- A `PocketXR-Tracking` log line every second while head tracking runs: the glasses found, where the head pose comes
  from, the tracking mode, the sensor rate, the pose, and in plain words what is wrong when there is no pose. The
  Glasses report includes the newest line.
- Pocket XR and the add-on are prepared for Google Play (docs/PLAY.md).
- The add-on has its own screen. Before its accessibility service or notification access is switched on, it says what
  each one reads, what it is used for and that nothing leaves the phone, and it goes on to Android's page only when you
  tap "Agree and turn on". Pocket XR's buttons for both open that screen.
- Notification access is switched on by you in Android's own page, after the add-on's explanation, instead of silently
  through Shizuku. An add-on from before this version is still turned on through Shizuku.
- A copy of Pocket XR from Google Play gets its updates from Google Play: it hides "Check for updates" and links to the
  add-on's Play page.
- A privacy policy: [PRIVACY.md](PRIVACY.md).
- The add-on is version 1.1.

## 1.1.10: one-finger scroll, Exit, clearer head tracking diagnostics

- One-finger scroll on Spatial Mouse: slide one finger on the pad to scroll the window under the dot, and the dot holds
  still while you scroll. A tap still clicks and press and hold still drags. It's on by default, with a switch in the
  Menu, and the tutorial and the hint mention it. (#35)
- Exit Pocket XR: a new Exit action on the Pocket XR notification and an Exit Pocket XR row at the end of the trackpad
  Menu. It closes the Space, hand and head tracking and the notification, and nothing opens by itself again until you
  open Pocket XR. The tutorial's last page says where it is.
- Head tracking diagnostics now has Copy all and Share buttons that copy or share the whole screen as text, not just
  one line.
- Glasses that send head tracking over USB HID (like XREAL's Air family, and the newer XREAL-made glasses on USB
  3318:0442) are now named as such in the diagnostics and the Glasses report, instead of blaming a missing USB network.
  Pocket XR does not read head tracking over HID yet, so on these glasses the Space stays head locked.
- The "no USB network" line names the phone's own system: One UI only on Samsung phones, Android on others.
- The Glasses report lists each USB interface with its type (HID, CDC NCM, audio and so on), and says which head
  tracking link the glasses use.
- When a second window of an app (like Chrome) takes the app from your first window while Menu, Open a new instance
  is off, the first window now says so and offers Turn on and reopen, instead of saying the app can only show one
  window. That message now shows only when the switch is already on. The Menu row explains what the switch is for.

## 1.1.9: easier setup, Spatial Mouse on the Retroid Nova, head tracking on Android 11

- Spatial Mouse now aims with the top edge of the screen as you hold it, whichever way the system turned the screen.
  On the Retroid Nova, 1.1.8 still went portrait and tilting the left side moved the dot up and down. Now it stays
  landscape and tilting the top edge does. (#33)
- Head tracking now also works on phones that reach the glasses over their other USB network link, as some Android 11
  phones do.
- New users now get set up as they go. On XREAL One glasses (One, One Pro, 1S), the first-run tutorial starts with a
  short Glasses setup page: use Follow mode, turn Stabilizer off, then look left and right to check. It also shows the
  first time a new model is plugged in, and any time from Menu, Glasses setup. If the glasses look like they're in
  Anchor mode, a card offers that page in one tap. (#31)
- The tutorial has a Spatial Mouse page that shows how to hold your device: upright on a phone, sideways like a
  controller on a landscape handheld. (#33)
- Apps that can only show one window, like Chrome on Android 11, no longer leave a window saying Reopen / Close. It now
  says the app moved to your newest window, with one button to close the old one.

## 1.1.8: Follow mode on the One, Spatial Mouse on landscape handhelds

- On XREAL One glasses, the hint now says to use Follow mode (not Anchor) with Stabilizer off. In Anchor mode the
  glasses hold the picture still themselves, on top of Pocket XR's head tracking, so windows moved the wrong way on
  each turn. (#31)
- On handhelds whose screen is landscape by nature, like the Retroid Nova, Spatial Mouse now stays landscape and aims
  with the top edge. Before, it turned the screen to portrait and aimed with the side edge. Phones work as before. (#33)

## 1.1.7: level calibration for the One Pro

- The level calibration now takes glasses tilted up to 40 degrees. The XREAL One Pro's is steeper than the Aura's, so
  it was refused, and its windows sat too high or too low. Run the level calibration once after updating.

## 1.1.6: Developer settings you can find

- The trackpad's Menu ends with a "Developer settings" switch. Before, the Developer card only opened with a hidden
  long press on the Menu's title.

## 1.1.5: recording and reports on more phones

- Recording the glasses could save an empty video on some phones (seen on a Retroid). It now uses a video surface
  those phones accept, and if nothing was recorded it says so instead of "Saved".
- The Glasses report is shared as a file too, so a file manager can save it to Downloads.

## 1.1.4: One Pro windows stay level

- On the XREAL One Pro, windows rolled as you turned your head. Its factory calibration was applied in a way only
  checked on the Aura; Pocket XR now uses its own level calibration there, as on the One.
- The Glasses report shows the factory calibration's numbers.

## 1.1.3: allow in Shizuku with one tap

- When Shizuku is running but hasn't allowed Pocket XR yet, the trackpad now says so, and one tap opens Shizuku's
  allow dialog. Before, the button was only under Menu, Pocket XR Settings, Spatial windows.

## 1.1.2: landscape handhelds

- On a device whose screen is landscape by nature, such as a Retroid, Pocket XR starts on the Horizontal Trackpad.
  Before, it started on the Vertical one, which turned the screen on its side. A page you chose is kept.
- The first tutorial fits short screens.
- Pocket XR no longer closes at start when Android refuses its log folder.

## 1.1.1: Android 11 to 13

- On Android 11, Pocket XR closed as soon as the glasses were plugged in (seen on a Galaxy S20 FE). It now runs there.
- App windows in the Space now open on Android 11 to 13 too. Before, they needed Android 14, and the Space opened
  empty on older phones. Tested on Android 11 and 13; there, windows run at the refresh rate Android gives them.

## 1.1.0: the add-on, so Pocket XR installs everywhere

- In some countries Google Play Protect blocks installing a sideloaded app that uses an accessibility service or
  notification access. Pocket XR now uses neither. Both moved to a second, optional app: the Pocket XR add-on. Pocket XR
  itself installs everywhere, and the Space, the trackpad and hand tracking in the Space work without the add-on.
- The add-on gives you the cursor outside the Space (flat DeX mode) and the Notifications page. If you use either,
  install the add-on from its own release and turn it on again: its pointer under Accessibility, and notification
  access from the Notifications page. Pocket XR's Hands screen shows what's missing.
- Glasses whose display name the phone shows differently (seen on an Honor Magic V5 with an XREAL One Pro) were taken
  for unknown glasses, and the picture could be upside down. Pocket XR now also uses the glasses' USB id.
- Updated build tools and libraries (Android Gradle Plugin 9.5, Gradle 9.8.2, Compose 1.12).

## 1.0.1: crash reports

- If Pocket XR closes unexpectedly, the next time you open it, it offers to send a crash report: by email or as a
  GitHub bug, both filled in already. You see the report before it's sent, and nothing is sent unless you send it.
  It holds the error, the app version, your phone model and Android version.
- The README explains the Play Protect block some countries show at install ("This app can request access to
  sensitive data"), and how to install with adb instead.

## 1.0.0 (2 November 2026): the first public release

Pocket XR was developed privately through 107 test versions on a Galaxy Z Flip 7 with XREAL Aura and One glasses. This
is the first version shared with everyone.

### Windows in space

- Any Android app opens as a window around you, at its own size and distance. Windows can be dragged by their edges,
  resized from a corner, curved, and pushed further or pulled closer.
- Snapping, including into the space between two windows, resized to fit.
- Adjust all: move, push, pull or resize every window together, from the Menu, the Control Center, or by holding both
  hands up.
- Arrange layouts for any number of windows, and presets that reopen a set of windows exactly where they were.
- Window buttons: Back, Reopen, Switch app (keeps the window's place and size), Wide view, Close.
- Wide view gives phone-shaped apps a landscape screen.
- A launcher with search, the date and time, and the phone's battery, cell signal and Wi-Fi.
- A Control Center: layouts, presets, Wi-Fi, Bluetooth, notifications, quick settings and recentre.
- Record the glasses: a clean 1080p video of what you see, saved to Movies/Pocket XR.

### Seeing it

- 3D side by side, with each window at a real depth. Pocket XR switches the glasses to 3D by itself where they allow
  it.
- Head tracking from the glasses' own motion sensor, with prediction and paced to the glasses' display, so windows
  stay put.
- A design made for see-through glasses: dark glass, light rims, depth for what you're pointing at.

### Controls

- A phone trackpad with tap, two-finger scroll and pinch, three-finger swipes and a scroll strip, plus buttons for
  the keyboard, recentre, and moving, resizing, pushing, pulling and curving a window. It also works on a Galaxy Z
  Flip's cover screen.
- The Spatial Mouse: point the phone like a laser.
- Hand tracking on glasses with a camera (XREAL Aura): point, pinch, drag, two-handed resize.
- Typing from the phone's keyboard into the focused window.

### Glasses

- Tested on the XREAL Aura and the XREAL One. The One Pro and 1S are expected to work and are in community testing.
- A Glasses report (Pocket XR Settings, Advanced), for reporting how your glasses work.
- Each model's own field of view, sensor axes and calibration.

### The app

- Settings for spatial windows, hands and the trackpad, each with a reset to Pocket XR's defaults.
- An update check against GitHub Releases, at most once a day, which can be turned off. Updates also come through
  Obtainium.
