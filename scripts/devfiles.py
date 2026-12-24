"""Reads one of Trace dev's private files over USB, for the other scripts (decision 827).

First through Trace dev's own read-only door (app/src/debug/.../review/PcFilesProvider.kt), which works on every build;
then, for a Trace dev from before that door, through `run-as` (debuggable builds only). Never the real Trace.
"""
import os
import shutil
import subprocess
import time
from pathlib import Path

PACKAGE = "app.trace.android.debug"


class PhoneError(Exception):
    pass


def adb_path():
    exe = Path(os.environ.get("LOCALAPPDATA", "")) / "Android/Sdk/platform-tools/adb.exe"
    return str(exe) if exe.exists() else shutil.which("adb") or "adb"


def run(*args, timeout=300):
    env = dict(os.environ, MSYS_NO_PATHCONV="1")  # Git Bash would rewrite the phone's paths
    for attempt in range(3):
        done = subprocess.run([adb_path(), *args], capture_output=True, env=env, timeout=timeout)
        if b"cannot connect to daemon" not in done.stderr:
            break
        time.sleep(2)  # adb's own helper on the PC was restarting: the command never reached the phone
    return done


def prepare_code(package):
    """Does now what Android otherwise does some night while charging: compiles the app's most-used code in advance.
    True if it worked. It can't on a debuggable build. First the app hands Android its list of that code (it's in the
    APK); without this step the compiling "succeeds" and prepares nothing.
    """
    run("shell", f"am broadcast --include-stopped-packages -a androidx.profileinstaller.action.INSTALL_PROFILE "
                 f"-n {package}/androidx.profileinstaller.ProfileInstallReceiver")
    run("shell", f"cmd package compile -m speed-profile -f {package}")
    lines = run("shell", "dumpsys package dexopt").stdout.decode("utf-8", errors="replace").split(f"[{package}]", 1)
    return len(lines) == 2 and "status=speed-profile" in lines[1].split("\n  [", 1)[0]


def understand(out, err):
    """What `content read` said: "file", "missing", "no door" (an older Trace dev) or "no phone"."""
    text = err.decode("utf-8", errors="replace")
    if "no devices" in text or "device offline" in text or ("device" in text and "not found" in text):
        return "no phone"
    # The tool reports its errors as text and still ends with "success"; no file read here starts like this.
    text += out[:400].decode("utf-8", errors="replace") if out.startswith((b"Error while accessing", b"[ERROR]")) else ""
    if "Could not find provider" in text or "Unknown authority" in text:
        return "no door"
    if "Error while accessing" in text or "Exception" in text or "[ERROR]" in text:
        return "missing" if "FileNotFound" in text else "refused: " + text.strip()[:300]
    return "file"


def read(path):
    """The bytes of [path] (relative to the app's data folder), or None when there's no such file."""
    done = run("exec-out", "content", "read", "--uri", f"content://{PACKAGE}.pcfiles/{path}")
    answer = understand(done.stdout, done.stderr)
    if answer == "file":
        return done.stdout
    if answer == "missing":
        return None
    if answer == "no phone":
        raise PhoneError("no phone connected")
    if answer != "no door":
        raise PhoneError(answer)
    done = run("exec-out", "run-as", PACKAGE, "cat", path)
    if done.stdout.startswith(b"run-as:"):
        raise PhoneError(done.stdout.decode("utf-8", errors="replace").strip())
    if done.returncode != 0 or done.stdout.startswith(b"cat:"):
        return None
    return done.stdout
