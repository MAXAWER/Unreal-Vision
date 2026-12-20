# Unreal Vision 0.6 — stabilised apps, screen size and depth, 3D/VR, PC monitor, SteamVR

## Intent

The user watches YouTube while walking and wants the picture to float smoothly in front of them,
not be glued to the glasses. They want the screen's size and distance adjustable, using the two
eyes of the glasses for real depth; 3D and VR video; the phone + glasses as a monitor for a
Windows PC over Wi‑Fi or USB with gaming-grade latency; and a first step towards using the
glasses as a SteamVR headset. The user asked for all of it at once.

Device under test: ASUS ROG Phone 8, Android 16, Nreal Air 1 (3DoF IMU, 1920×1080 per eye,
46° diagonal, side-by-side mode 3840×1080 at up to 90 Hz). Nothing can be run on a device or on
Windows from the development container: the user tests and reports.

## Goals

1. **Stabilisation for every app.** The default window mode becomes «Экран» (one virtual
   screen): apps run on a virtual display that the stabilised scene draws, so smooth follow and
   fixed placement work for YouTube and all other apps. Existing installs on «Прямой» move to
   «Экран» once. Apps that block capture (FLAG_SECURE: Netflix, banks…) show black on a virtual
   display; the app notices that, reopens them directly on the glasses and remembers them.
2. **Screen size and distance.** Two settings, «Размер» (diagonal, inches) and «Расстояние»
   (metres), as for a real TV. Size scales the picture through the projection, so head tracking
   and the head pointer stay correct. With «Объём» on, the glasses switch to side-by-side and
   each eye gets its own picture, shifted for the chosen distance (binocular disparity).
3. **3D video from any app.** «3D-видео» splits the picture of the focused window for the two
   eyes: SBS (half / full), top-bottom (half / full), with an eye swap.
4. **VR player.** A built-in player for files and links: flat 2D/3D films on a virtual cinema
   screen, 360° and 180° (mono, top-bottom, side-by-side), rendered per eye with head tracking.
5. **Head sensors for apps (experiment).** Through Android's virtual devices, apps on a virtual
   screen receive the glasses' rotation as the phone's own gyroscope / rotation vector, so 360°
   videos and Cardboard-style apps follow the head. Feasibility is only known on the device.
6. **PC monitor.** A Windows program (`pc/`): tray app, pairing by PIN, a virtual monitor through
   the signed Parsec Virtual Display Driver (extend or make primary) or duplication of an existing
   monitor, DXGI capture, hardware H.264/HEVC through Media Foundation, audio, mouse/keyboard
   input, autostart, and a Windows service mode for the lock screen. Transport UVLink v1
   (`docs/uvlink/PROTOCOL.md`) over Wi‑Fi or USB tethering. On the phone the PC is a window of
   the scene: stabilised, sized, on a desktop like any app.
7. **SteamVR (start).** An OpenVR driver that presents the glasses as a 3DoF HMD, takes the pose
   from the phone and hands SteamVR's frames to the host program for streaming; the phone shows
   them full-screen in side-by-side mode.

## Non-goals / anti-goals

* No positional tracking, controllers or hand tracking (the glasses do not have them).
* Not a Moonlight/Sunshine client; the PC side is our own program speaking UVLink.
* Must not regress what works: direct mode, desktops, built-in access, the existing settings.
* No root, no Shizuku, no USB debugging for the PC link.

## Approaches considered

* **Stereo picture:** (a) a GL compositor that takes the whole scene from an off-screen virtual
  display; (b) draw the existing view tree twice from a parent view with per-eye canvas
  transforms. **Chosen: (b)** — no change to how windows, cursor and input work, no extra
  frame of latency; per-eye differences (disparity, 3D split) are canvas operations recorded by
  the parent per pass. Limitation: the 3D split cannot be applied inside multi-desktop planes.
* **PC side:** (a) build on Sunshine/Apollo with a Moonlight client in the app (GPL, a second
  product for the user to configure, no room for SteamVR); (b) our own host. **Chosen: (b)**, as
  the user asked for a program that pairs with the app; virtual monitor via the Parsec VDD (signed,
  dynamic add/remove through IOCTLs), C++ so that the SteamVR driver shares code and toolchain.
* **USB:** adb forwarding (needs USB debugging, which the user does not want) vs. USB tethering
  (a plain network): **tethering**.

## Decisions left to the builder

Exact UI layout, defaults of bitrate (40 Mbit/s Wi‑Fi, 80 Mbit/s USB), jitter buffer sizes,
and the SteamVR pipe message layout.
