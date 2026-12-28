"""Read-only, profile-scoped game views. No focus change or input events."""
import io
from pathlib import Path
import re
import sys

from PIL import Image, ImageGrab


def saved(profile):
    directory = profile.resolve() / "screenshots"
    if not directory.is_dir() or directory.resolve() != directory:
        return []
    return sorted((p for p in directory.glob("*.png")
                   if re.fullmatch(r"\d{4}-\d\d-\d\d_\d\d\.\d\d\.\d\d(?:_\d+)?\.png", p.name)
                   and p.is_file() and not p.is_symlink() and p.resolve().parent == directory
                   and p.stat().st_size <= 32 * 1024**2),
                  key=lambda p: p.stat().st_mtime_ns, reverse=True)[:12]


def matches(profile, name, args):
    if not name or name.lower() not in ("java.exe", "javaw.exe") or not args:
        return False
    if not any(arg in ("net.fabricmc.loader.impl.launch.knot.KnotClient",
                       "net.fabricmc.loader.launch.knot.KnotClient",
                       "net.minecraft.client.main.Main") for arg in args):
        return False
    if args.count("--gameDir") != 1:
        return False
    idx = args.index("--gameDir") + 1
    return (idx < len(args) and Path(args[idx]).is_absolute()
            and Path(args[idx]).resolve() == profile.resolve())


def window_image(profile):
    if sys.platform != "win32":
        raise RuntimeError("Live capture needs Windows. Use a saved F2 capture here.")
    import psutil
    import win32gui as gui
    import win32process

    def eligible(hwnd):
        if not hwnd or not gui.IsWindowVisible(hwnd) or gui.IsIconic(hwnd):
            return False
        if gui.GetClassName(hwnd) not in ("SDL_app", "GLFW30") or not gui.GetWindowText(hwnd).startswith("Minecraft"):
            return False
        try:
            process = psutil.Process(win32process.GetWindowThreadProcessId(hwnd)[1])
            return matches(profile, process.name(), process.cmdline())
        except (psutil.Error, OSError):
            return False

    windows = []
    def collect(hwnd, _):
        if eligible(hwnd):
            windows.append(hwnd)
        return True
    gui.EnumWindows(collect, None)
    if len(windows) != 1 or not eligible(windows[0]):
        raise RuntimeError("Need one visible, unminimized Minecraft window for this profile. Try saved mode.")
    image = ImageGrab.grab(window=windows[0])
    if not eligible(windows[0]) or image.convert("L").getextrema()[1] < 5:
        raise RuntimeError("Game image unavailable. Try saved mode.")
    return image


def photo(profile, source, index, view):
    if source == "live" and index == 0:
        image = window_image(profile)
    elif source == "saved" and 0 <= index < 12:
        files = saved(profile)
        if index >= len(files):
            raise ValueError("No matching saved Minecraft screenshot")
        with Image.open(files[index], formats=["PNG"]) as original:
            if original.width * original.height > 34_000_000:
                raise ValueError("Screenshot too large")
            image = original.convert("RGB")
    else:
        raise ValueError("Use live index zero or a recent saved photo")
    w, h = image.size
    if view == "center":
        image = image.crop((w//6, h//8, w-w//6, h*4//5))
    elif view == "menu":
        image = image.crop((w//4, h//8, w-w//4, h-h//8))
    elif view != "full":
        raise ValueError("Invalid camera view")
    image.thumbnail((1600, 1000))
    image.info.clear()
    data = io.BytesIO()
    image.save(data, format="PNG")
    return data.getvalue()
