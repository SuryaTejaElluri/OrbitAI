"""OrbitAI Windows companion.

    python -m orbit_companion login      sign in once (the session is kept in Windows Credential Manager)
    python -m orbit_companion            run in the system tray
    python -m orbit_companion --headless run without a tray icon (logs to the console)
    python -m orbit_companion logout     sign out
"""

from __future__ import annotations

import argparse
import asyncio
import getpass
import logging
import sys
import threading
import webbrowser

from orbit_companion.client import AuthError, OrbitClient
from orbit_companion.config import Config, config_dir
from orbit_companion.service import Companion


def tray_icon_image():
    """The OrbitAI orb, drawn at runtime (no image files to ship)."""
    from PIL import Image, ImageDraw

    size = 64
    image = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw = ImageDraw.Draw(image)
    draw.ellipse((6, 10, 58, 54), outline=(34, 211, 238, 255), width=3)
    draw.ellipse((18, 18, 46, 46), fill=(139, 140, 248, 255))
    draw.ellipse((48, 16, 58, 26), fill=(255, 255, 255, 255))
    return image


def cmd_login(config: Config) -> int:
    email = input(f"OrbitAI email{f' [{config.email}]' if config.email else ''}: ").strip() or (config.email or "")
    password = getpass.getpass("Password: ")
    config.email = email
    client = OrbitClient(config)
    try:
        asyncio.run(client.login(email, password))
    except AuthError as exc:
        print(exc)
        return 1
    config.save()
    print(f"Signed in. Settings and your approved apps list: {config_dir() / 'companion.json'}")
    return 0


def cmd_logout(config: Config) -> int:
    asyncio.run(OrbitClient(config).logout())
    print("Signed out.")
    return 0


def cmd_run(config: Config, headless: bool) -> int:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(message)s")
    if headless:
        import os

        # ORBIT_COMPANION_DRY_RUN=1: print what would be opened instead of opening it (for testing).
        launcher = (lambda target: print(f"[dry run] would start {target}", flush=True)) if os.environ.get("ORBIT_COMPANION_DRY_RUN") else None
        companion = Companion(OrbitClient(config), notify=lambda title, text: print(f"[{title}] {text}", flush=True), **({"launcher": launcher} if launcher else {}))
        try:
            asyncio.run(companion.run())
        except KeyboardInterrupt:
            pass
        return 0

    import pystray

    icon = pystray.Icon("OrbitAI", tray_icon_image(), "OrbitAI")
    loop = asyncio.new_event_loop()
    companion = Companion(OrbitClient(config), notify=lambda title, text: icon.notify(text, title))

    def worker() -> None:
        asyncio.set_event_loop(loop)
        loop.run_until_complete(companion.run())

    def toggle_notifications(_icon, _item) -> None:
        config.notifications = not config.notifications
        config.save()

    def quit_app(_icon, _item) -> None:
        loop.call_soon_threadsafe(companion.stop)
        icon.stop()

    icon.menu = pystray.Menu(
        pystray.MenuItem(lambda _item: f"OrbitAI: {companion.status}", None, enabled=False),
        pystray.MenuItem("Open dashboard", lambda *_: webbrowser.open(config.server)),
        pystray.MenuItem("Reminder notifications", toggle_notifications, checked=lambda _item: config.notifications),
        pystray.MenuItem("Quit", quit_app),
    )
    threading.Thread(target=worker, daemon=True).start()
    icon.run()
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(prog="orbit_companion", description="OrbitAI Windows companion")
    parser.add_argument("command", nargs="?", choices=["run", "login", "logout"], default="run")
    parser.add_argument("--headless", action="store_true", help="no tray icon; print notifications")
    parser.add_argument("--server", help="OrbitAI server address (saved for next time)")
    args = parser.parse_args()
    config = Config.load()
    if args.server:
        config.server = args.server.rstrip("/")
        config.save()
    if args.command == "login":
        return cmd_login(config)
    if args.command == "logout":
        return cmd_logout(config)
    return cmd_run(config, args.headless)


if __name__ == "__main__":
    sys.exit(main())
