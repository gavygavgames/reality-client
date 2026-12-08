# Reality Client

A small, custom **Minecraft: Java Edition launcher** written from scratch in Java (Swing UI), built for a private survival server shared between a group of friends ("Reality SMP").

Reality Client is a personal, non-commercial project. It launches the official game by downloading it directly from Mojang/Microsoft — it does **not** bundle, modify, or redistribute any Minecraft game files.

**Website & download:** https://gavygavgames.github.io/reality-client/

![Reality Client](docs/home.png)

## What it does

- **Profiles** — multiple game setups (version + mod loader + RAM + isolated game directory), each managed from a Dawn-style home screen.
- **Vanilla & Fabric** — launches vanilla Minecraft, or Fabric with automatic mod-dependency resolution (reads each mod's `fabric.mod.json` and fetches missing dependencies from Modrinth).
- **Microsoft sign-in** — official Microsoft account login via the **OAuth 2.0 device-code flow**. See "Authentication" below.
- **Multi-account / multi-instance** — several accounts can be added and launched in parallel instances.
- **Host a server** — download and run a vanilla or Fabric server locally from inside the launcher, with a live console.
- **Crash viewer** — if the game crashes, the launcher surfaces the crash report automatically.

## Authentication

Reality Client signs players in with their **own Microsoft accounts** so they can play online and use their real profile/skin.

- Uses the **device-code flow** — the user signs in through their browser on Microsoft's own pages. **The launcher never sees, stores, or transmits the user's password.**
- Scope requested: `XboxLive.signin offline_access`.
- Flow: Microsoft OAuth → Xbox Live → XSTS → Minecraft Services.
- Only a **refresh token** is stored locally on the player's machine (never a password), and only to avoid re-signing-in every launch.
- Azure app type: **public client**, personal Microsoft accounts, redirect URI `https://login.microsoftonline.com/common/oauth2/nativeclient`.

## Scope & audience

This is a hobby launcher used by a handful of friends for one private server. It is not distributed publicly as a commercial product and makes no attempt to circumvent Minecraft ownership checks — every player signs in with their own licensed Microsoft/Minecraft account.

## Tech

Java 25 · Gradle · Swing + FlatLaf · gson. Packaged for Windows with `jpackage`.

## Build

```bash
./gradlew run          # launch the GUI
./gradlew jar          # build the jar
./gradlew packageExe   # Windows only: build the installer .exe (needs WiX Toolset v3)
```

You don't need to set a Java path. Gradle uses a JDK 25 if one is installed, or downloads one automatically.

The app version comes from `VERSION` in `LauncherGui.java`.

## Releasing

1. Change `VERSION` in `LauncherGui.java` (for example to `2.3`) and push.
2. On GitHub, make a new Release with the tag `v2.3` and publish it.
3. The "Build installer on release" GitHub Action builds `RealityClient-Setup-2.3.exe` and attaches it to the release. The launcher's auto-updater picks it up from there.

## Website

The website lives in `docs/` (`docs/index.html`) and is hosted free on GitHub Pages from the `main` branch, `/docs` folder. The Download button always points at the newest release automatically.
