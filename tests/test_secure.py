"""Tests for https addresses."""

from __future__ import annotations

import asyncio
from pathlib import Path
import ssl
import subprocess

from aiohttp.test_utils import TestServer
from conftest import Tablet
from homeassistant.core import HomeAssistant
import pytest

MAKE_CERTIFICATE = """
openssl req -x509 -newkey rsa:2048 -nodes -keyout key.pem -out cert.pem -days 2 \
    -subj /CN=home.test -addext subjectAltName=DNS:{name}
keytool -importcert -noprompt -file cert.pem -keystore trust.p12 -storepass changeit -alias home
"""


@pytest.mark.parametrize(("name", "accepted"), [("localhost", True), ("other.test", False)])
async def test_certificate(
    hass: HomeAssistant, voice, java_classes, hass_access_token, tmp_path: Path, name, accepted
) -> None:
    """A certificate for this address works, one for another address does not."""
    await hass.async_add_executor_job(
        lambda: subprocess.run(
            ["sh", "-ec", MAKE_CERTIFICATE.format(name=name)],
            cwd=tmp_path, check=True, capture_output=True,
        )
    )
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    await hass.async_add_executor_job(
        context.load_cert_chain, tmp_path / "cert.pem", tmp_path / "key.pem"
    )
    server = TestServer(hass.http.app, scheme="https")
    await server.start_server(ssl=context)
    await hass.async_start()
    process = await asyncio.create_subprocess_exec(
        "env", "-u", "JAVA_TOOL_OPTIONS", "java",
        f"-Djavax.net.ssl.trustStore={tmp_path}/trust.p12",
        "-Djavax.net.ssl.trustStorePassword=changeit",
        "-cp", java_classes, "TestTablet",
        stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.DEVNULL,
    )
    app = Tablet(process, f"https://localhost:{server.port}")
    # Skip the login, to test the WebSocket itself.
    app.do(f"save url {app.url}")
    app.do(f"save token {hass_access_token}")
    if not accepted:
        # The server complains about the refused connection, which is what we want.
        hass.loop.set_exception_handler(lambda loop, details: None)
    app.do("start")
    if accepted:
        await app.until(connected=True)
    else:
        await app.until(connected=False)
        await asyncio.sleep(2)
        assert not any(e.get("connected") for e in app.seen)
    process.kill()
    await process.wait()
    await server.close()
