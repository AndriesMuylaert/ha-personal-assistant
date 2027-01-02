"""Tests for the screensaver."""

import subprocess


def test_rest(java_classes: str) -> None:
    """Show her, the avatar after a while, and the black screen."""
    done = subprocess.run(
        ["java", "-cp", java_classes, "TestRest"], capture_output=True, text=True, check=False
    )
    assert done.stdout.strip() == "ok", done.stderr
