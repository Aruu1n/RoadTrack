# RoadTrack

A minimalist navigation HUD for Android, made to be reflected in a car windshield.
Pure black screen, seven-segment digits, a 3D map that follows the road, and **Civvy**,
a short-spoken voice assistant that works offline.

Free and open source (GNU GPL v3). No accounts and no API keys.

## Features

- **HUD:** speed, time, ETA (minutes and distance), battery and a status line. You can move,
  resize and hide every box.
- **Mirror modes** for the windshield reflection: normal, mirrored left/right, mirrored
  up/down, or 180°.
- **Map:** 2D or 3D follow view, box or circle shape, edge fade, a red car dot, the route,
  a dimmer alternative route, and a next-road card that fades away on its own.
- **Hills:** *3D BETA* opens a small 3D road pop-up before a real climb or descent.
  *3D V2* turns the whole map box into that 3D road. Both go back to the normal map when
  the road levels out.
- **Presets:** MINE (your layout), ALL, FOCUS (big map and time), MAP only, SPEED only. Plus
  **Preset 1, 2 and 3**: three more layouts of your own. An empty one starts as a copy of the
  screen; anything you move, resize or hide while it is on is kept in that preset.
- **Speedometer:** DIGITAL (seven segments) or ANALOG, a round gauge with a needle that
  glides between GPS fixes. Its scale runs to 180 km/h and widens to 320 km/h above 165.
  Choose it in the sidebar under Speedometer.
- **Speed limit:** the road's limit from OpenStreetMap (where mapped) in a small sign beside
  the speed. The speed turns red 5 km/h over the limit, and Civvy says "Over the limit." once.
- **Heat guard:** warns at 42 °C battery temperature; at 45 °C it dims the screen and pauses
  the map until the phone is back under 40 °C.
- **Rain alert:** checks the next hour every 15 minutes: "Rain in about 30 minutes."
- **Home and Work:** save the current destination as Home or Work, then pick it from the list
  or say "Hey Civvy, take me home" / "go to work".
- **Trip summary** on arrival: distance, time and average speed.
- **Now playing:** when music starts or the song changes (Spotify, YouTube Music or any
  player), a card with the album cover, song and artist slides onto the map and fades away.
  Turn on **Now playing** in the box list to get a NOW PLAYING box instead, which you can move
  and resize like the others. Both show the cover, a progress line in a colour taken from the
  cover, and the time left. (Also under NOW PLAYING: POP-UP, BOX or OFF.)
- **Keeps navigating with the screen off** or another app in front (a "RoadTrack is
  navigating" notification shows while a route is on).
- **Offline map:** saves the map around the route (or 15 km around you), about 5 MB for a city,
  so it still shows with no signal. Routes and search still need the internet.
- **Open when the car connects** (optional): opens RoadTrack when the phone joins the car's
  Bluetooth.
- **Civvy (offline voice):**
  - spoken turns: "In 150 metres, turn left onto Summit Avenue.";
  - message announcements that stay discreet (Messenger, WhatsApp, Messages, Telegram, Viber,
    Instagram, Gmail): "Maria, on Messenger. A question.", or "…Read it?". Under Civvy → Say
    you choose WHO, + HINT, ASK FIRST or READ IT, which reads every message out loud
    ("Maria, on Messenger: are you on your way?"; anyone in the car hears it). Emoji and smileys
    are never read aloud. A busy group chat is spoken once every 5 minutes, but each new message
    still pops up. Replies you send (for example from a Messenger chat head) are not announced;
  - a message pop-up at the top of the map, styled like the next-road card: who and the app
    (plus the hint), then the words while Civvy reads them; it fades away on its own;
  - calls: "Maria is calling." Say "answer" or "decline";
  - quick replies: "Hey Civvy, reply on my way" (also "I'm driving", "call you later",
    "okay"). Civvy asks "Reply to Maria: On my way. Send it?" and sends it on "yes", through
    the chat app's own reply button;
  - voice commands after "Hey Civvy":
    - music: next song, previous, pause, play, volume up / down;
    - "play Spotify": resumes the last song Spotify played. If Spotify is closed, RoadTrack
      opens it for a moment, comes straight back to the HUD, and the music starts a few
      seconds later;
    - messages: "what is the notification" or "read it" (the latest), quiet; "read messages
      out loud" turns on READ IT, "stop reading messages" goes back to who + hint;
    - "read notifications": Civvy lists up to six recent messages by number ("One, Maria on
      Messenger. Two, …") and you answer "two", "the first one", "next one", "all" or "stop".
      Messages still in the notification shade from before RoadTrack opened are included.
      "Read all notifications" reads them all;
    - questions: what time is it, how long;
    - places: take me home, go to work;
    - presets: activate focused mode, map mode, speed mode, my preset, activate all,
      preset one / two / three;
    - boxes: "disable time", "hide the map", "enable charge and ETA" (time, speed, charge,
      ETA, map, status);
    - track mode: "track mode", "set start line", "add sector", "set finish line",
      "edit track", "best lap", "reset laps", "clear sectors", "mute", "unmute", "exit track", "start lap",
      "next lap", "stop lap", "cancel lap", and "I understand" for the track mode warning.
  - **Mute:** tap the speaker by the lap time, use the sidebar switch, or say "Hey Civvy,
    mute". Lap callouts, directions and read-outs go quiet while track mode is on; answers
    to "Hey Civvy" still speak. It stays muted next time until you unmute.
- **Track mode:** a lap timer on a track you make from the road. Tap the flag at the top of
  the sidebar.
  - **Warning first:** every time you turn track mode on, a warning comes up: closed courses
    and private land only, never public roads; set it up while parked; mount the phone firmly;
    GPS times are estimates. Tap I UNDERSTAND (or say "I understand") to go on.
  - **Circuit:** set start A where you are and drive a lap back to A. Every time you cross A
    in the same direction is a lap.
  - **Timing by hand:** if crossing the line doesn't start or stop the timer (weak GPS, a
    line set a bit off), use START LAP, NEXT LAP or STOP at the bottom of the map, the
    sidebar buttons, or say "start lap" / "next lap" / "stop lap" / "cancel lap". These laps
    are marked HAND. One that didn't cover about the whole track is marked PART and doesn't
    count for best laps, gaps or sector records.
  - **Track editor:** "Edit track and sectors on map" (or "New track on map") in the
    sidebar opens the movable map, like picking a destination. Press and hold to place A
    (the start line), then B, C… The route between them follows the roads (free
    Valhalla routing, with OSRM as backup; straight lines if you're offline). Drag a
    letter to move it, tap one to select it and DELETE it, and hold on the blue line to
    put a sector between two letters. CIRCUIT / A TO B switches the kind (in A to B the
    last letter is the finish, in green), UNDO steps back, SAVE keeps it.
  - **Sectors:** A, B, C and back to A is three sectors, A–B, B–C and C–A, each timed on
    its own. Up to 7 (B to H). With none, the lap is split into thirds. A track you drove
    keeps the line you drove: A stays put and the sectors snap onto it, and your best times
    are kept. Changing a planned route clears its best times (you're asked first). You can
    also tap ADD SECTOR on screen as you drive, or say "Hey Civvy, add sector".
  - **A to B:** set start A and the finish (or draw it in the editor). Every run after
    that is timed, sector by sector.
  - **Screen:** the HUD's 3D map in the middle, following you with the track ahead in blue
    and the sectors lettered. Before the first GPS fix it waits at A. The lap progress has its own box (a ring and "62%", with metres
    done), and the whole track in 2D has its own mini box with A, B, C and you on it.
  - Lap times are worked out between GPS positions, so they're good to about a tenth of a
    second.
  - Also on screen: the lap time, the live gap to your best lap with a green or red bar,
    speed and top speed, best, last and ideal lap (your best sectors added together), and
    the last laps.
  - Sectors: each lap is split into thirds. Purple is your best ever, green is faster than
    last lap, yellow is slower.
  - Civvy calls out each lap: "Lap 3. 1 minute 8.3. Best lap, 4 tenths faster."
  - Tracks are saved with their records, and loaded again when you come back to them.
  - For closed circuits, karting, track days and private roads, or for timing a regular drive.
    Do not race on public roads.
- **Test drive:** a 20-second practice route in the sidebar, to see everything working
  without driving.
- **Launch demo:** a simulated 0 to 330 km/h run on a straight strip, with a pause at every
  gear change, to show off the speedometer. It is only a simulation, nothing to do on a road.

## Build and run

1. Install [Android Studio](https://developer.android.com/studio). Open this folder and let
   Gradle sync. The first sync downloads Civvy's voices, voice engine and speech recognizer
   (about 200 MB, see *Credits*), so it takes a while.
2. On the phone, turn on **Developer options → USB debugging**. On Xiaomi phones, also turn
   on **Install via USB**.
3. Plug in the phone, pick it in the device list and press **Run**.
4. Allow location. For voice commands, allow the microphone. For message announcements,
   turn on *Announce messages* in the sidebar and allow notification access.

The app is built for 64-bit ARM phones (`arm64-v8a`) and was made on a Redmi Note 12 4G.

## Use it

| Action | How |
|---|---|
| Set a destination | Share a place from Google Maps (or any `geo:` link) to RoadTrack, or search in the sidebar |
| Open the sidebar / layout mode | Long-press anywhere. Drag a box to move it, drag its edges to resize. |
| Windshield reflection | Double-tap anywhere to cycle the mirror modes |
| Presets, voice, map view, brightness | Sidebar |

## Privacy

- Location goes only to the route, search and speed-limit services below. The rain check sends
  a rounded position (about 1 km) to Open-Meteo.
- Message announcements read notifications on the phone. Nothing is stored or sent
  anywhere, and only the apps and people you switch on are announced.
- Voice commands are recognized on the phone (Vosk). Audio never leaves it. RoadTrack
  only listens while it is on screen, or while a route is on.
- Release builds don't write message text or what Civvy hears to the system log.

## Why

Lots of people have an old phone lying in a drawer. RoadTrack turns one into a heads-up display:
lay it on the dashboard and its pure-black screen reflects only the bright parts into the
windshield.

## Safety and disclaimer

RoadTrack is a hobby project, not certified navigation. You use it at your own risk. The app
shows this every time you open it from the home screen (not when it comes back from another
app, and never during a route), and it is always in the sidebar under **Safety**.

- Set the destination and layout before you drive. Don't handle the phone while driving.
- **Made for night drives.** In daylight the reflection is hard to see, and a phone on the
  dashboard in the sun can overheat. Stop using it if the phone gets hot.
- **Never leave the phone inside a parked car.** Heat can damage the battery.
- Keep the phone flat and secured so it can't slide or block your view.
- **Check your local laws on phone mounts and phone use while driving before using RoadTrack.**
  Rules differ by country and region: some limit where a device may sit on the dashboard or
  windshield, and most ban handling a phone while driving.
- Don't place the phone or a mount over an airbag panel.
- Directions, speed and arrival times can be wrong. Always follow road signs and traffic rules.

The software is provided without any warranty (see sections 15 and 16 of the [license](LICENSE)).

## Code map

| Area | File |
|---|---|
| Screen, sidebar, presets, display modes | `MainActivity.java` |
| Movable/resizable boxes | `ui/HudBoard.java` |
| Seven-segment digits | `ui/SevenSegmentView.java` |
| Analog speedometer | `ui/AnalogGaugeView.java` |
| GPS and speed smoothing | `gps/LocationTracker.java` |
| Map, route lines, follow camera | `map/HudMap.java`, `assets/hud_style.json` |
| 3D road view (BETA pop-up and V2) | `ui/Road3DView.java`, `route/ClimbDetector.java` |
| Routing | `route/ValhallaRouter.java`, `route/OsrmRouter.java` |
| Next-road card, message and alert pop-up | `ui/TurnBannerView.java`, `ui/NoticeView.java` |
| Speed limit, rain | `route/SpeedLimits.java`, `net/Rain.java` |
| Screen-off navigation, car auto-start | `NavService.java`, `CarReceiver.java` |
| Offline map | `map/OfflineMaps.java` |
| Now playing, "play Spotify" | `media/NowPlaying.java`, `ui/NowPlayingView.java`, `media/Spotify.java` |
| Civvy: announcements, commands | `civvy/Civvy.java`, `civvy/CivvyListener.java` |
| Civvy: voice and hearing | `civvy/PiperVoice.java`, `civvy/Ears.java` |
| Track mode, lap timing | `track/TrackMode.java`, `track/LapTimer.java`, `track/Track.java`, `ui/TrackScreen.java`, `map/TrackMap.java` |
| Test drive, lap simulation | `sim/TestDrive.java`, `sim/TrackSim.java` |

## Free services used

These public servers are free but meant for light use, so heavy use is not allowed. If many
people use the app, run your own servers.

- Map tiles: [OpenFreeMap](https://openfreemap.org)
- Routing: [Valhalla](https://valhalla1.openstreetmap.de) (FOSSGIS), falling back to the
  [OSRM](https://project-osrm.org) demo server
- Search: [Nominatim](https://nominatim.openstreetmap.org)
  ([usage policy](https://operations.osmfoundation.org/policies/nominatim/))
- Speed limits: the same Valhalla server (map matching)
- Weather: [Open-Meteo](https://open-meteo.com) (CC BY 4.0)

## Credits

- Map data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), ODbL.
  Tiles by [OpenFreeMap](https://openfreemap.org).
- [MapLibre Native](https://github.com/maplibre/maplibre-native) (BSD-2-Clause).
- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache-2.0) runs the voices.
  It uses [espeak-ng](https://github.com/espeak-ng/espeak-ng) (GPL-3.0) to read text, which is
  why RoadTrack is GPL-3.0.
- Voices from [Piper](https://github.com/rhasspy/piper):
  - **Alba** (`en_GB-alba-medium`): dataset licensed
    [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/);
  - **Cori** (`en_GB-cori-medium`): public domain, from LibriVox recordings.
- Speech recognition: [Vosk](https://alphacephei.com/vosk/) with `vosk-model-small-en-us-0.15`
  (Apache-2.0).

## License

RoadTrack is free software under the [GNU General Public License v3.0](LICENSE).
