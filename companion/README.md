# OrbitAI Windows companion

A small tray app for your Windows laptop:

- **Reminders** from OrbitAI pop up as Windows notifications, including ones you set by voice on your phone.
- **"Open Notepad on my laptop"**: OrbitAI can open apps on this laptop, but **only apps on your approved list**.
- **Live sync**: the laptop shows as *Online* under Connected Devices.

## Set up (once)

From this folder, in PowerShell:

```powershell
py -3 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -e .
.\.venv\Scripts\python.exe -m orbit_companion login
```

`login` asks for your OrbitAI email and password. Your session is kept in **Windows Credential Manager**, not in a file.

## Run

```powershell
.\.venv\Scripts\pythonw.exe -m orbit_companion
```

The OrbitAI orb appears in the system tray. Its menu has: status, Open dashboard, Reminder notifications on/off, and Quit.

To start it with Windows, put a shortcut to that command in `shell:startup`.

## Approved apps

Edit `%APPDATA%\OrbitAI\companion.json`. Under `"apps"`, the key is what you'd say and the value is the program, a full path, or a URI:

```json
"apps": {
  "notepad": "notepad.exe",
  "obsidian": "C:\\Users\\you\\AppData\\Local\\Programs\\Obsidian\\Obsidian.exe",
  "spotify": "spotify:"
}
```

Anything not on the list is refused, with a notification telling you so. The companion never runs commands it receives; it only starts programs from this list.

## Other options

- `python -m orbit_companion --headless`: run without a tray icon. Notifications are printed instead.
- Set `ORBIT_COMPANION_DRY_RUN=1`: print which app *would* open instead of opening it (useful for testing).
- `python -m orbit_companion --server https://your-server`: use a different OrbitAI server. It is saved in the settings file.
- `python -m orbit_companion logout`: sign out.

## Tests

```powershell
.\.venv\Scripts\python.exe -m pip install -e ".[dev]"
.\.venv\Scripts\python.exe -m pytest -q
```
