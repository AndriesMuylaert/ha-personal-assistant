<picture>
  <source media="(prefers-color-scheme: dark)" srcset="custom_components/voice_satellite_android/brand/dark_logo.png">
  <img alt="Voice Satellite" src="custom_components/voice_satellite_android/brand/logo.png" width="300">
</picture>

# Voice Satellite for Android Tablet

[![Open your Home Assistant instance and add this repository to HACS](https://my.home-assistant.io/badges/hacs_repository.svg)](https://my.home-assistant.io/redirect/hacs_repository/?owner=AndriesMuylaert&repository=voice-satellite-android&category=integration)

[![HACS](https://img.shields.io/badge/HACS-Custom-orange.svg?style=for-the-badge&logo=homeassistantcommunitystore&logoColor=white)](https://hacs.xyz/)
[![Home Assistant](https://img.shields.io/badge/Home%20Assistant-Custom%20Integration-blue.svg?style=for-the-badge&logo=homeassistant&logoColor=white)](https://www.home-assistant.io/)
[![Buy Me A Coffee](https://img.shields.io/badge/Buy%20Me%20A%20Coffee-Andries%20Muylaert-ffdd00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=black)](https://www.buymeacoffee.com/AndriesMuylaert)

> **This integration was made possible with the help of [Claude](https://claude.ai) from Anthropic.**

Turns a YC-SM08P Android wall tablet into a voice satellite for your own Home Assistant. Say **"Hey Jarvis"**, **"Hey Home"**, **"Okay Nabu"** or **"Hey Mycroft"**, and ask your question. Light flows along the edges of the screen while it listens, and the answer appears on top of whatever the tablet was showing.

> *Android* is a trademark of Google LLC. *SM08P* and *YC-SM08P* are product names of Portworld (Sunworld) Technology Co., Ltd. This is an independent community project, not affiliated with or endorsed by Google, Portworld, the Home Assistant project or the Open Home Foundation. Use it at your own risk.

![A Home Assistant dashboard with coloured light along the edges of the screen, a glowing orb and the word Listening](docs/listening.png)

## Requirements

| | |
|---|---|
| **Android** | **8.0 (Oreo) or newer**, with a microphone and a speaker |
| **Tablet** | Made for the YC-SM08P. Other Android tablets should work too, but have not been tested. Home Assistant then still shows them as a YC-SM08P. |
| **Home Assistant** | 2026.2 or newer, with a voice assistant that can hear and speak |

## Quick start

| Step | |
|---|---|
| 1. Check that your voice assistant can hear and speak | [![Open the voice assistants in Home Assistant](https://my.home-assistant.io/badges/voice_assistants.svg)](https://my.home-assistant.io/redirect/voice_assistants/) |
| 2. Download the integration with HACS, and restart Home Assistant | [![Open this repository in HACS](https://my.home-assistant.io/badges/hacs_repository.svg)](https://my.home-assistant.io/redirect/hacs_repository/?owner=AndriesMuylaert&repository=voice-satellite-android&category=integration) |
| 3. Add the integration | [![Add the integration to Home Assistant](https://my.home-assistant.io/badges/config_flow_start.svg)](https://my.home-assistant.io/redirect/config_flow_start/?domain=voice_satellite_android) |
| 4. Optional: add the MCP server, to get buttons for your devices in the assistant | [![Add the MCP server](https://my.home-assistant.io/badges/config_flow_start.svg)](https://my.home-assistant.io/redirect/config_flow_start/?domain=mcp_server) |
| 5. Install the app on the tablet | [Download the APK](https://github.com/AndriesMuylaert/voice-satellite-android/raw/main/Voice-Satellite-for-Android.apk) |

The steps are explained [below](#before-you-start-a-voice-assistant-in-home-assistant).

## What you see

The assistant appears **on top of your dashboard**, as in these pictures. Android only lets an app do this after you allow it to come to the foreground: open the app and tap **Show on top of other apps** (Android also calls this *Display over other apps*). **Without that permission you only hear the assistant, and see nothing.**

| You tapped the round button | The answer |
|---|---|
| ![Six devices that can be tapped, above the orb](docs/touch.png) | ![A card with the question and the answer, and below it the light that was switched on](docs/answer.png) |
| **A longer answer, while a timer runs** | **On an upright tablet, and when a timer ends** |
| ![A plan for the evening in a card that can be scrolled, below a timer](docs/long.png) | <img src="docs/portrait.png" width="48%" alt="The answer on an upright tablet"> <img src="docs/timer.png" width="48%" alt="A timer with a Stop button"> |

*The dashboards are real Home Assistant screens. The assistant on top of them is drawn on a computer by the app's own code, with example questions and devices. It can look slightly different on your tablet.*

**When you open the app from its icon, you see something else: the settings page**, for the login, the permissions and the wake words. After the setup you rarely need it. Tap **Show the assistant** there to try the assistant.

## What it does

- **The wake words are recognised on the tablet.** Audio only goes to your Home Assistant after a wake word or a touch.
- **Home Assistant does the thinking**, with the voice assistants you set up there: local ones, an AI model, or Home Assistant Cloud. Nothing else is needed.
- **Each wake word can have its own assistant.** For example an AI model for "Hey Jarvis", and the fast built-in one for "Hey Home".
- It asks back and keeps listening, shows the devices it switched, and can interrupt itself when you say the wake word again.
- Timers, announcements, and questions from automations.
- Type instead of talk, with the keyboard button.
- Optional: the light bar of the tablet shows what the assistant does, through [SM08P LED Bridge](https://github.com/AndriesMuylaert/android-sm08p-controllable-led).

There are two parts:

| Part | What it does |
|---|---|
| **Voice Satellite** app (`Voice-Satellite-for-Android.apk`) | The app on the tablet. It works on its own with the basics. |
| **Voice Satellite for Android Tablet** (`custom_components/voice_satellite_android`) | The integration, installable with HACS. It makes the tablet a real voice satellite: timers, announcements, an assistant for each wake word, and settings in Home Assistant. |

## Before you start: a voice assistant in Home Assistant

You need Home Assistant 2026.2 or newer, with a voice assistant that can hear and speak. Look under **Settings > Voice assistants**: your assistant needs a **speech-to-text** and a **text-to-speech** engine. Without them, follow Home Assistant's guide for [a fully local assistant](https://www.home-assistant.io/voice_control/voice_remote_local_assistant/) or [Home Assistant Cloud](https://www.home-assistant.io/voice_control/voice_remote_cloud_assistant/).

Then choose under **Expose** which devices the assistant may use.

[![Open the voice assistants in Home Assistant](https://my.home-assistant.io/badges/voice_assistants.svg)](https://my.home-assistant.io/redirect/voice_assistants/)

## 1. Install the integration

With HACS:

1. [![Open this repository in HACS](https://my.home-assistant.io/badges/hacs_repository.svg)](https://my.home-assistant.io/redirect/hacs_repository/?owner=AndriesMuylaert&repository=voice-satellite-android&category=integration)
   Or in HACS, open the three-dot menu, choose **Custom repositories**, and add `https://github.com/AndriesMuylaert/voice-satellite-android` with type **Integration**.
2. Download **Voice Satellite for Android Tablet** and restart Home Assistant.
3. [![Add the integration to Home Assistant](https://my.home-assistant.io/badges/config_flow_start.svg)](https://my.home-assistant.io/redirect/config_flow_start/?domain=voice_satellite_android)
   Or go to **Settings > Devices & services > Add integration** and search for **Voice Satellite for Android Tablet**. There is nothing to fill in.

Without HACS: copy `custom_components/voice_satellite_android` into the `custom_components` folder next to your `configuration.yaml`, restart, and do step 3.

### If you used a test version

Test versions from before this release had another internal name, `sm08p_assistant`. Home Assistant sees this one as a new integration. Do this once:

1. In **Settings > Devices & services**, open the old integration and delete it.
2. In HACS, remove the old version. Then add this repository again, download it, and restart Home Assistant.
3. Add the integration again (step 3 above), and install the new app over the old one. The login in the app stays.

The entities get the same names as before. Only the assistant that you chose for each wake word has to be chosen again.

## 2. Add the MCP server (optional)

[![Add the MCP server](https://my.home-assistant.io/badges/config_flow_start.svg)](https://my.home-assistant.io/redirect/config_flow_start/?domain=mcp_server)

The app uses Home Assistant's own **Model Context Protocol Server** for one thing: the **device buttons** that appear when you open the assistant by touch. It asks the server which devices you exposed to the assistant and how they are now, and switches them through it when you tap.

| | With the MCP server | Without it |
|---|---|---|
| Wake words, questions, voice control, timers, announcements | ✅ | ✅ |
| Devices that a spoken command just switched | ✅ | ✅ |
| Device buttons when you open the assistant by touch | ✅ | – |

So skip this step if you only want to talk.

## 3. Install the app

The tablet needs Android 8.0 or newer. You find the version under **Settings > About tablet**.

1. Copy [Voice-Satellite-for-Android.apk](Voice-Satellite-for-Android.apk) to the tablet and open it, or run `adb install Voice-Satellite-for-Android.apk`. Allow installing from this source if Android asks.
2. Open **Voice Satellite** and allow these three. All are needed:
   - **Use the microphone**, to hear you.
   - **Show on top of other apps**, to bring the assistant to the foreground over your dashboard.
   - **Keep running in the background**, to keep listening for the wake words.
3. Log in to Home Assistant. The app looks for it on your network. A separate Home Assistant user without administrator rights is enough, and the safest choice for a tablet on the wall.
4. Say a wake word, then your question. Under **Wake words** you see whether it hears you, and you can make it stricter or more eager.

The tablet appears in Home Assistant by itself. Repeat this for each tablet. After a reboot the app starts by itself.

[![Show the integration in Home Assistant](https://my.home-assistant.io/badges/integration.svg)](https://my.home-assistant.io/redirect/integration/?domain=voice_satellite_android)

## 4. Use it

| Do this | To |
|---|---|
| Say a wake word, or tap the round button | Start talking. You can drag the button anywhere. |
| Tap the orb while you talk | End your sentence now. |
| Tap outside the cards | Close the assistant. |
| Say a wake word while it speaks | Interrupt it. |
| Say a wake word while a timer rings | Stop the timer. |

In Home Assistant you get these for each tablet (the exact names can differ on your system):

| Entity | What it does |
|---|---|
| `assist_satellite.sm08p_tablet` | The satellite. Shows idle, listening, processing or responding. |
| `select.sm08p_tablet_assistant_for_hey_jarvis` | The assistant for "Hey Jarvis". |
| `select.sm08p_tablet_assistant_for_hey_home` | The assistant for "Hey Home". |
| `select.sm08p_tablet_assistant_for_okay_nabu` | The assistant for "Okay Nabu". |
| `select.sm08p_tablet_assistant_for_hey_mycroft` | The assistant for "Hey Mycroft". |
| `select.sm08p_tablet_finished_speaking_detection` | How long a pause ends your sentence. |
| `switch.sm08p_tablet_microphone_off` | Switches the microphone off. Only a touch on the tablet itself can then start it. |
| `number.sm08p_tablet_assistant_volume` | How loud it speaks. |
| `button.sm08p_tablet_start_listening` | Starts listening, for example from a motion sensor. |

Example: ask a question, and act on the answer.

```yaml
alias: Ask to close the blinds
triggers:
  - trigger: sun
    event: sunset
actions:
  - action: assist_satellite.ask_question
    data:
      entity_id: assist_satellite.sm08p_tablet
      question: It is getting dark. Shall I close the blinds?
      answers:
        - id: "yes"
          sentences:
            - "yes [please]"
            - "close them"
            - "sure"
    response_variable: answer
  - if: "{{ answer.id == 'yes' }}"
    then:
      - action: cover.close_cover
        target:
          area_id: living_room
```

## The wake words

All four are [microWakeWord](https://github.com/OHF-Voice/micro-wake-word) models, the same kind as in the Home Assistant Voice Preview Edition. The app runs them with its own small engine, without native libraries.

- **Hey Jarvis**, **Okay Nabu** and **Hey Mycroft** are the official models by Kevin Ahrendt.
- **Hey Home** was trained for this project, because no such model existed. It learned only from computer voices, so expect it to be less accurate than "Hey Jarvis". It also reacts to longer phrases that start the same, like "Hey Home Assistant".

All four are on after the installation. Every extra wake word is an extra chance of a false alarm, so switch off what you do not use, in the app or in Home Assistant.

Measured with the app's own engine, on computer voices in rooms with echo and noise, at the normal setting:

| | Hey Jarvis | Hey Mycroft | Okay Nabu | Hey Home |
|---|---|---|---|---|
| Recognised, voices like those in the training | 98% | 81% | 67% | 85% |
| Recognised, three other computer voices | 88% | 80% | 47% | 53% |
| False alarms in 26 minutes of recorded speech by real people | 0 | 0 | 0 | 2 |

This only compares them with each other, in difficult conditions. Nobody measured them with real people saying the wake words, or on the tablet. Computer voices also say "Nabu" in odd ways. The exact training data of the three official models is not known.

If it reacts too often, make it stricter in the app, or switch "Hey Home" off there. If it does not hear you, choose **Eager**.

To use your own model, replace a `.tflite` and `.json` pair in `android-app/app/src/main/assets/wake`, change the list in `Prefs.java`, and build the app. Models for ESPHome work, models for openWakeWord do not.

## Problems

- **The tablet has no screen for "Show on top of other apps".** Run `adb shell appops set be.sm08p.assistant SYSTEM_ALERT_WINDOW allow`.
- **It does not react to the wake word.** Open the app and look at the bar under **Wake words** while you say it. If it says there is no sound, another app is using the microphone, or Android blocks it. Check the three permissions, and restart the tablet.
- **"Home Assistant can't understand speech yet" or "can't speak yet".** The assistant misses a speech engine. See [Before you start](#before-you-start-a-voice-assistant-in-home-assistant).
- **It understands you, but does nothing.** Expose the device under **Settings > Voice assistants > Expose**.
- **No devices when you open it by touch.** Add the MCP server (step 2), and expose lights, switches, fans or covers. Locks and alarms are never shown there.
- **The app cannot find Home Assistant.** Type the IP address, like `192.168.1.10`. Android 11 often cannot find names that end in `.local`.
- **https gives an error.** Android does not accept a self-made certificate. Use the local http address, or a certificate from a known authority.
- **It hears itself.** Lower the volume. The tablet has its speaker close to its microphone.

## Privacy and safety

- Before a wake word, audio stays in the memory of the tablet and is thrown away.
- Your password goes only to Home Assistant. The app keeps a login token in its own storage. To end its access, choose **Log out**, or remove it in Home Assistant under your profile > **Security**.
- With an `http://` address, everybody on your own network could in theory read along. That is the same for every app that uses this address.
- Anyone who can talk to the tablet can use what you expose. Think twice about locks and garage doors.

## Building the app

The source is in `android-app`, in plain Java without libraries. Android only installs an update over the existing app if both are signed with the same key, so put the key as `signing.p12` in `android-app`. It is not in this repository, and must never be. To make a new key instead (you then have to uninstall the old app first):

```
keytool -genkeypair -keystore signing.p12 -storetype PKCS12 -storepass sm08p-assistant -alias assistant -keyalg RSA -keysize 3072 -validity 10950 -dname "CN=Voice Satellite"
```

`build.sh` builds the APK on Ubuntu or Debian, and is how the included APK was made. The Gradle files are for Android Studio and have not been tested.

## Running the tests

The tests run the app's own code against a real Home Assistant, including the wake word engine against the official one. You need Python 3.14, a Java development kit, OpenSSL and, on Ubuntu or Debian, one package with Android's JSON code.

```
sudo apt install libandroid-json-java
pip install -r requirements_test.txt
python tests/requirements.py | xargs pip install
pytest
```

`tests/preview/run.sh` draws the pictures in `docs`.

## Credits

- Wake word training and the three official models: [microWakeWord](https://github.com/OHF-Voice/micro-wake-word) and [its models](https://github.com/esphome/micro-wake-word-models), Apache 2.0.
- Audio front end: ported from [TensorFlow](https://github.com/tensorflow/tflite-micro) (Apache 2.0) and [KISS FFT](https://github.com/mborgerding/kissfft) by Mark Borgerding (BSD 3-clause). See [NOTICE](NOTICE).
- Voices used to train "Hey Home": [Piper Sample Generator](https://github.com/rhasspy/piper-sample-generator) (MIT). Background sounds: the ESC-10 part of [ESC-50](https://github.com/karolpiczak/ESC-50) by K. J. Piczak (CC BY).

**Author:** [Andries Muylaert](https://github.com/AndriesMuylaert)

This integration was made possible with the help of **[Claude](https://claude.ai)** from [Anthropic](https://www.anthropic.com).

## Support

Do you enjoy this project? You can support me by buying me a coffee ☕ Scan the QR code or click it. Thank you!

[![QR code to buy Andries Muylaert a coffee](docs/buymeacoffee-qr.png)](https://www.buymeacoffee.com/AndriesMuylaert)
