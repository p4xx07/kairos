"""Write a launchd plist for a 10:00 daily run plus login catch-up."""

import plistlib
import shutil
from pathlib import Path

LABEL = "com.kairos.classifier"
LEGACY_LABEL = "com.ripiano.classifier"  # legacy name: the LaunchAgent written before the rename to Kairos


def legacy_agent_notice(home):
    """How to remove a LaunchAgent written before the rename, or None. Both would run the classifier every day."""
    legacy = home / "Library/LaunchAgents" / f"{LEGACY_LABEL}.plist"
    if not legacy.exists():
        return None
    return "\n".join([
        f"A LaunchAgent from before the rename is still installed: {legacy}",
        "It runs the same classifier, so remove it before loading the new one:",
        f"  launchctl bootout gui/$(id -u)/{LEGACY_LABEL}",
        f"  rm {legacy}",
    ])


def main():
    uv = shutil.which("uv")
    if not uv:
        raise SystemExit("Install uv first and rerun this script")
    project = Path(__file__).resolve().parent
    logs = Path.home() / ".local/share/kairos-classifier"
    logs.mkdir(parents=True, exist_ok=True, mode=0o700)
    destination = Path.home() / f"Library/LaunchAgents/{LABEL}.plist"
    destination.parent.mkdir(parents=True, exist_ok=True)
    data = {
        "Label": LABEL,
        "ProgramArguments": [uv, "run", "--project", str(project), "python", str(project / "classify.py")],
        "StartCalendarInterval": {"Hour": 10, "Minute": 0},
        "RunAtLoad": True,
        "StandardOutPath": str(logs / "classifier.out.log"),
        "StandardErrorPath": str(logs / "classifier.err.log"),
    }
    destination.write_bytes(plistlib.dumps(data))
    print(f"Wrote {destination}")
    notice = legacy_agent_notice(Path.home())
    if notice:
        print(notice)
    print(f"Load with: launchctl bootstrap gui/$(id -u) {destination}")


if __name__ == "__main__":
    main()
