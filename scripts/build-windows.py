"""Build the portable desktop app in build/Windows with the Kotlin wrapper's JBR."""

import os
from pathlib import Path
import shutil
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "build"
NAME = "Meshtastic Desktop"
OUTPUT = BUILD / "Windows" / NAME


def find_jpackage():
    if os.environ.get("DESKTOP_JDK"):
        return Path(os.environ["DESKTOP_JDK"]) / "bin" / "jpackage.exe"
    cache = Path(os.environ.get("KOTLIN_SHARED_CACHE_DIR", Path(os.environ["LOCALAPPDATA"]) / "JetBrains/Kotlin"))
    tools = list(cache.glob("extract.cache/*jbrsdk-25*/jbrsdk-*/bin/jpackage.exe"))
    if not tools:
        raise SystemExit("Set DESKTOP_JDK to the JetBrains Runtime SDK containing bin/jpackage.exe.")
    return max(tools, key=lambda tool: tool.stat().st_mtime)


def publish(jar):
    OUTPUT.parent.mkdir(exist_ok=True)
    if OUTPUT.resolve() != OUTPUT:
        raise SystemExit(f"Unexpected output path: {OUTPUT}")
    current = OUTPUT.parent.resolve()
    if current.name != "Windows":
        current.rename(OUTPUT.parent)

    if OUTPUT.exists():
        # Reuse the launcher and bundled runtime. Replace only the completed application JAR.
        target = OUTPUT / "app" / "app.jar"
        expected = (
            target,
            OUTPUT / "app" / ".jpackage.xml",
            OUTPUT / f"{NAME}.exe",
            OUTPUT / "runtime" / "bin" / "server" / "jvm.dll",
        )
        if target.resolve() != target or not all(path.is_file() for path in expected):
            raise SystemExit(f"Refusing to replace an unrecognized folder: {OUTPUT}")
        jar.replace(target)
        return

    subprocess.run([
        find_jpackage(), "--type", "app-image", "--name", NAME,
        "--input", jar.parent, "--main-jar", jar.name, "--dest", OUTPUT.parent,
        "--icon", ROOT / "desktopApp/src/main/resources/icon.ico",
        "--java-options", "--enable-native-access=ALL-UNNAMED",
    ], check=True)


def main():
    subprocess.run(
        [ROOT / "kotlin.bat", "package", "-m", "desktopApp", "-f", "executable-jar"], cwd=ROOT, check=True
    )
    jar = BUILD / "tasks" / "_desktopApp_executableJarJvm" / "desktopApp-jvm-executable.jar"
    (BUILD / "temp").mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=BUILD / "temp") as work:
        staged = Path(work) / "app.jar"
        shutil.copyfile(jar, staged)
        publish(staged)
    print(OUTPUT / f"{NAME}.exe")


if __name__ == "__main__":
    try:
        main()
    except PermissionError as error:
        raise SystemExit(f"Close the desktop app from the system tray and retry. {error}") from error
    except subprocess.CalledProcessError as error:
        raise SystemExit(error.returncode) from error
