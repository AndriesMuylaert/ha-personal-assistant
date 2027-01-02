"""Prints the packages that the installed Home Assistant version needs for these tests."""

from importlib.util import find_spec
import json
from pathlib import Path

USED = (
    "assist_pipeline", "assist_satellite", "bluetooth", "conversation", "ffmpeg", "local_calendar",
    "mcp_server", "recorder", "tts"
)

components = Path(find_spec("homeassistant").origin).parent / "components"
found = set()
for name in USED:
    found.update(json.loads((components / name / "manifest.json").read_text())["requirements"])
print("\n".join(sorted(found)))
