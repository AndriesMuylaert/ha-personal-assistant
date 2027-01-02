<picture>
  <source media="(prefers-color-scheme: dark)" srcset="custom_components/voice_satellite_android/brand/dark_logo.png">
  <img alt="Personal Assistant" src="custom_components/voice_satellite_android/brand/logo.png" width="300">
</picture>

# Personal Assistant for Android

[![Open your Home Assistant instance and add this repository to HACS](https://my.home-assistant.io/badges/hacs_repository.svg)](https://my.home-assistant.io/redirect/hacs_repository/?owner=AndriesMuylaert&repository=personal-assistant-android&category=integration)

[![HACS](https://img.shields.io/badge/HACS-Custom-orange.svg?style=for-the-badge&logo=homeassistantcommunitystore&logoColor=white)](https://hacs.xyz/)
[![Home Assistant](https://img.shields.io/badge/Home%20Assistant-Custom%20Integration-blue.svg?style=for-the-badge&logo=homeassistant&logoColor=white)](https://www.home-assistant.io/)
[![Buy Me A Coffee](https://img.shields.io/badge/Buy%20Me%20A%20Coffee-Andries%20Muylaert-ffdd00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=black)](https://www.buymeacoffee.com/AndriesMuylaert)

> **This integration was made possible with the help of [Claude](https://claude.ai) from Anthropic.**

Turns an Android wall tablet into a personal assistant with a face, for your own Home Assistant. Say **"Hey Jarvis"**, **"Hey Home"**, **"Okay Nabu"** or **"Hey Mycroft"**, and ask your question. An avatar listens, thinks and answers, in the middle of what happens in your home. Or choose the calm Siri look, with light along the edges of your dashboard.

> *Android* is a trademark of Google LLC. *SM08P* and *YC-SM08P* are product names of Portworld (Sunworld) Technology Co., Ltd. This is an independent community project, not affiliated with or endorsed by Google, Portworld, the Home Assistant project or the Open Home Foundation. Use it at your own risk.

![An android woman with a glowing headset answers a question. Around her: the time, the calendar, recent changes, and the energy view with grid usage, solar power, batteries and the energy price](docs/avatar.jpg)

## Requirements

| | |
|---|---|
| **Android** | **8.0 (Oreo) or newer**, with a microphone and a speaker |
| **Tablet** | This works on any Android tablet, except the LED functionality for the YC-SM08P tablet. Other Android tablets should work too, but have not been tested. |
| **Home Assistant** | 2026.2 or newer, with a voice assistant that can hear and speak |

## Quick start

| Step | |
|---|---|
| 1. Check that your voice assistant can hear and speak | [![Open the voice assistants in Home Assistant](https://my.home-assistant.io/badges/voice_assistants.svg)](https://my.home-assistant.io/redirect/voice_assistants/) |
| 2. Download the integration with HACS, and restart Home Assistant | [![Open this repository in HACS](https://my.home-assistant.io/badges/hacs_repository.svg)](https://my.home-assistant.io/redirect/hacs_repository/?owner=AndriesMuylaert&repository=personal-assistant-android&category=integration) |
| 3. Add the integration | [![Add the integration to Home Assistant](https://my.home-assistant.io/badges/config_flow_start.svg)](https://my.home-assistant.io/redirect/config_flow_start/?domain=voice_satellite_android) |
| 4. Optional: add the MCP server, to get buttons for your devices in the assistant | [![Add the MCP server](https://my.home-assistant.io/badges/config_flow_start.svg)](https://my.home-assistant.io/redirect/config_flow_start/?domain=mcp_server) |
| 5. Install the app on the tablet | [Download the APK](https://github.com/AndriesMuylaert/personal-assistant-android/raw/main/Personal-Assistant-for-Android.apk) |

The steps are explained [below](#before-you-start-a-voice-assistant-in-home-assistant).

## What you see

The assistant appears **on top of your dashboard**, as in these pictures. Android only lets an app do this after you allow it to come to the foreground: open the app and tap **Show on top of other apps** (Android also calls this *Display over other apps*). **Without that permission you only hear the assistant, and see nothing.**

### The avatar

She looks at you, moves her mouth with the sound of her voice, and shows what she does: listening, thinking, happy when it worked, concerned when it did not. Everything behind her comes from your Home Assistant:

- **The rings** are the last 24 hours, with now at the top. A bright part is a time when something was on: a light, the heating, a media player, or motion.
- **On the left**: the time and the calendars you choose. Below them, free in the room, what just changed. Each change leaves after a minute, or after 3, 5 or 10 if you choose so.
- **On the right**: what you take from the grid, home usage, the heat pump, solar power with the forecast, the home battery, the energy price of today, the charge of the car and the EV charger. You only see what you have and choose.
- **The battery in her chest** is the one of the tablet.

The hexagon **Configuration** opens the settings. There, **Avatar in front** lets her stay on the screen, also without a conversation: then touch her to talk. The hexagon **Home Assistant** opens the official Home Assistant app, with the icon of that app, or its page in the Play Store when you do not have it. She makes room for it, and comes back when you talk to her or with the screensaver.

| On an upright tablet | As a screensaver |
|---|---|
| ![The avatar on an upright tablet, with devices to tap](docs/avatar-portrait.jpg) | ![The avatar without a conversation, looking around](docs/avatar-screensaver.jpg) |

### The Siri look

| Listening | The answer |
|---|---|
| ![A dashboard with coloured light along the edges, a glowing orb and the word Listening](docs/listening.png) | ![A card with the question and the answer, and below it the light that was switched on](docs/answer.png) |
| **You tapped the round button** | **On an upright tablet, and when a timer ends** |
| ![Six devices that can be tapped, above the orb](docs/touch.png) | <img src="docs/portrait.png" width="48%" alt="The answer on an upright tablet"> <img src="docs/timer.png" width="48%" alt="A timer with a Stop button"> |

*The dashboards are real Home Assistant screens. The assistant is drawn on a computer by the app's own code, with example questions, devices and measurements. It can look slightly different on your tablet.*

### The configuration

Open the app from its icon for the settings. Each hexagon shows whether it is ready (✓), needs you (!) or is off (–).

![The avatar with eleven hexagons around her, connected to her head by lines, and a panel that says Home Assistant connected](docs/configuration.jpg)

| Choose | To |
|---|---|
| **Home Assistant** | Log in, and open or add the integration. |
| **Android permissions** | Allow what the assistant needs. |
| **Wake words** | Choose them, make them stricter or more eager, and test them. |
| **Sound and microphone** | Volume, sounds, microphone off, the round button, and the name of the tablet. |
| **SM08P light bar** | A colour for listening, thinking, speaking, and for a timer or a problem. |
| **Avatar or Siri look** | The look, and what happens when nobody touches the screen for 1, 5, 10 or 30 minutes: nothing, the avatar, or a black screen. |
| **MCP devices** | Which kinds of devices appear as buttons: lights, media players, cameras, groups, switches and more. |
| **History background** | What the rings show, how long a change stays in the list (1, 3, 5 or 10 minutes), and how busy the background is. |
| **Energy** | The sensors: grid usage, home usage, heat pump, solar and its forecast, home battery, EV charger, car charge and the energy price of today. The first time they are filled in from your Energy dashboard, or found by name. After that, the view shows exactly what is chosen here. Grid usage turns red above the power that you choose, and is negative while you deliver back. Batteries are green, orange from 50% and red from 20%. A car that sleeps keeps its last known charge. The price graph works with every sensor that keeps the prices of the day in its details, and with Nord Pool. |
| **Avatar in front** | Let her stay on the screen. |
| **Calendar** | Which calendars appear, with or without titles. None at first, because everyone in the room can read them. |

If a tablet cannot draw the avatar, the app uses the Siri look and says why under **Avatar or Siri look**. That page also shows how many pictures a second your tablet makes. For the avatar, keep **Android System WebView** up to date in the Play Store.

## What it does

- **The wake words are recognised on the tablet.** Audio only goes to your Home Assistant after a wake word or a touch.
- **Home Assistant does the thinking**, with the voice assistants you set up there: local ones, an AI model, or Home Assistant Cloud. Nothing else is needed.
- **Each wake word can have its own assistant.** For example an AI model for "Hey Jarvis", and the fast built-in one for "Hey Home".
- It asks back and keeps listening, shows the devices it switched, and can interrupt itself when you say the wake word again.
- Timers, announcements, and questions from automations.
- **The tablet is also a media player.** [Chime TTS](https://github.com/nimroddolev/chime_tts) and every text-to-speech action can use it: the assistant appears and says it, with her mouth following the sound.
- Type instead of talk, with the keyboard button.
- Optional: the light bar of the tablet shows what the assistant does, through [SM08P LED Bridge](https://github.com/AndriesMuylaert/android-sm08p-controllable-led).

There are two parts:

| Part | What it does |
|---|---|
| **Personal Assistant** app (`Personal-Assistant-for-Android.apk`) | The app on the tablet. It works on its own with the basics. |
| **Personal Assistant for Android** (`custom_components/voice_satellite_android`) | The integration, installable with HACS. It makes the tablet a real voice satellite: timers, announcements, an assistant for each wake word, and settings in Home Assistant. |

## Before you start: a voice assistant in Home Assistant

You need Home Assistant 2026.2 or newer, with a voice assistant that can hear and speak. Look under **Settings > Voice assistants**: your assistant needs a **speech-to-text** and a **text-to-speech** engine. Without them, follow Home Assistant's guide for [a fully local assistant](https://www.home-assistant.io/voice_control/voice_remote_local_assistant/) or [Home Assistant Cloud](https://www.home-assistant.io/voice_control/voice_remote_cloud_assistant/).

Then choose under **Expose** which devices the assistant may use.

[![Open the voice assistants in Home Assistant](https://my.home-assistant.io/badges/voice_assistants.svg)](https://my.home-assistant.io/redirect/voice_assistants/)

## 1. Install the integration

With HACS:

1. [![Open this repository in HACS](https://my.home-assistant.io/badges/hacs_repository.svg)](https://my.home-assistant.io/redirect/hacs_repository/?owner=AndriesMuylaert&repository=personal-assistant-android&category=integration)
   Or in HACS, open the three-dot menu, choose **Custom repositories**, and add `https://github.com/AndriesMuylaert/personal-assistant-android` with type **Integration**.
2. Download **Personal Assistant for Android** and restart Home Assistant.
3. [![Add the integration to Home Assistant](https://my.home-assistant.io/badges/config_flow_start.svg)](https://my.home-assistant.io/redirect/config_flow_start/?domain=voice_satellite_android)
   Or go to **Settings > Devices & services > Add integration** and search for **Personal Assistant for Android**. There is nothing to fill in.

Without HACS: copy `custom_components/voice_satellite_android` into the `custom_components` folder next to your `configuration.yaml`, restart, and do step 3.

## 2. Add the MCP server (optional)

[![Add the MCP server](https://my.home-assistant.io/badges/config_flow_start.svg)](https://my.home-assistant.io/redirect/config_flow_start/?domain=mcp_server)

The app uses Home Assistant's own **Model Context Protocol Server** for one thing: the **device buttons** that appear when you open the assistant by touch. It asks the server which devices you exposed to the assistant and how they are now, and switches them through it when you tap. In the app you choose which kinds appear. This is only about the buttons: what you can control by voice, you choose in Home Assistant under **Settings > Voice assistants > Expose**. Locks and alarm panels are only shown, a tap never opens them.

| | With the MCP server | Without it |
|---|---|---|
| Wake words, questions, voice control, timers, announcements | ✅ | ✅ |
| Devices that a spoken command just switched | ✅ | ✅ |
| The same, when your AI assistant does not tell which devices it switched: the device or room you named | ✅ | – |
| Device buttons when you open the assistant by touch | ✅ | – |

So skip this step if you only want to talk.

## 3. Install the app

The tablet needs Android 8.0 or newer. You find the version under **Settings > About tablet**.

1. Copy [Personal-Assistant-for-Android.apk](Personal-Assistant-for-Android.apk) to the tablet and open it, or run `adb install Personal-Assistant-for-Android.apk`. Allow installing from this source if Android asks.
2. Open **Personal Assistant** and allow these three. All are needed:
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
| Tap the microphone (or the orb) while you talk | End your sentence now. |
| Tap the avatar, or outside the cards | Close the assistant. With **Avatar in front** on, and nobody talking: start talking. |
| Tap a camera in the list of devices | See its picture. |
| Touch the screensaver or the black screen | Go back to your dashboard. |
| Say a wake word while the screen is black | She comes back and listens. |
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
| `media_player.sm08p_tablet_media_player` | Says every sound that is played on it. |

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

### Let her speak, also with Chime TTS

Play speech on the media player of the tablet, and the assistant appears and says it. With [Chime TTS](https://github.com/nimroddolev/chime_tts), a chime goes before it:

```yaml
action: chime_tts.say
data:
  entity_id: media_player.sm08p_tablet_media_player
  chime_path: bells
  message: The washing machine is ready.
  tts_platform: tts.home_assistant_cloud
  volume_level: 0.6
  announce: true
```

Use your own text-to-speech entity for `tts_platform`. It also works with `tts.speak`, and with sounds under **Media**.

- You also see the text, when it is known: for speech of Home Assistant, and for `chime_tts.say` with the media player as `entity_id`. Otherwise she speaks without a text on the screen.
- The volume is the same as **Assistant volume**. Chime TTS puts it back afterwards.
- Something new replaces what she is saying. A wake word or a touch interrupts it.
- It is made for speech and short sounds. She would also "sing" a song, and stay on the screen until it ends.
- The media player is not shared with your voice assistants at first. You can change that under **Settings > Voice assistants > Expose**.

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

- **Chime TTS says nothing.** Its folder for temporary files has to be in a media folder of Home Assistant, which is so by default (`/media/sounds/temp/chime_tts/`). Look at its own log for the reason.
- **The tablet has no screen for "Show on top of other apps".** Run `adb shell appops set be.sm08p.assistant SYSTEM_ALERT_WINDOW allow`.
- **It does not react to the wake word.** Open the app and look at the bar under **Wake words** while you say it. If it says there is no sound, another app is using the microphone, or Android blocks it. Check the three permissions, and restart the tablet.
- **"Home Assistant can't understand speech yet" or "can't speak yet".** The assistant misses a speech engine. See [Before you start](#before-you-start-a-voice-assistant-in-home-assistant).
- **It understands you, but does nothing.** Expose the device under **Settings > Voice assistants > Expose**.
- **A number is missing in the energy view.** It shows exactly the sensors under **Energy** in the app, so choose the sensor there. Power needs a sensor in W or kW. A car that sleeps keeps its last known percentage of the past 10 days.
- **No button after a spoken command.** Check in **MCP devices** in the app that the buttons are on, and the kind of the device too. A lamp behind a switch is a switch. If your AI assistant only answers with text, also add the MCP server (step 2) and expose the device.
- **A change does not appear in the list.** Choose its kind under **History background**. Doors and locks, covers and switches are off at first, and a lamp behind a switch is a switch.
- **No devices when you open it by touch.** Add the MCP server (step 2), and expose the devices. Then check **MCP devices** in the app: only the kinds that are on there appear.
- **The app cannot find Home Assistant.** Type the IP address, like `192.168.1.10`. Android 11 often cannot find names that end in `.local`.
- **The Siri look appears instead of the avatar.** Update **Android System WebView** and restart the tablet. Under **Avatar or Siri look** you see the reason.
- **The avatar moves slowly.** The app lowers the detail by itself. Choose the background **Calm** and switch the Matrix rain off, or use the Siri look.
- **https gives an error.** Android does not accept a self-made certificate. Use the local http address, or a certificate from a known authority.
- **It hears itself.** Lower the volume. The tablet has its speaker close to its microphone.

## Privacy and safety

- Before a wake word, audio stays in the memory of the tablet and is thrown away.
- Your password goes only to Home Assistant. The app keeps a login token in its own storage. To end its access, choose **Log out**, or remove it in Home Assistant under your profile > **Security**.
- With an `http://` address, everybody on your own network could in theory read along. That is the same for every app that uses this address.
- The avatar shows what happens in your home to everyone who can see the tablet. Choose the rings, the calendars and the energy with that in mind. Nothing of it leaves your network.
- Anyone who can talk to the tablet can use what you expose. Think twice about locks and garage doors.

## Building the app

The source is in `android-app`, in plain Java without libraries. Android only installs an update over the existing app if both are signed with the same key, so put the key as `signing.p12` in `android-app`. It is not in this repository, and must never be. To make a new key instead (you then have to uninstall the old app first):

```
keytool -genkeypair -keystore signing.p12 -storetype PKCS12 -storepass sm08p-assistant -alias assistant -keyalg RSA -keysize 3072 -validity 10950 -dname "CN=Personal Assistant"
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

`tests/preview/run.sh` draws the pictures of the Siri look in `docs`. To see the avatar and the configuration with example data, open the two pages in `android-app/app/src/main/assets/web` in a browser.

## Credits

- Shape of the avatar: started from the canonical face model of [MediaPipe](https://github.com/google-ai-edge/mediapipe) (Apache 2.0).
- Wake word training and the three official models: [microWakeWord](https://github.com/OHF-Voice/micro-wake-word) and [its models](https://github.com/esphome/micro-wake-word-models), Apache 2.0.
- Audio front end: ported from [TensorFlow](https://github.com/tensorflow/tflite-micro) (Apache 2.0) and [KISS FFT](https://github.com/mborgerding/kissfft) by Mark Borgerding (BSD 3-clause). See [NOTICE](NOTICE).
- Voices used to train "Hey Home": [Piper Sample Generator](https://github.com/rhasspy/piper-sample-generator) (MIT). Background sounds: the ESC-10 part of [ESC-50](https://github.com/karolpiczak/ESC-50) by K. J. Piczak (CC BY).

**Author:** [Andries Muylaert](https://github.com/AndriesMuylaert)

This integration was made possible with the help of **[Claude](https://claude.ai)** from [Anthropic](https://www.anthropic.com).

## Support

Do you enjoy this project? You can support me by buying me a coffee ☕ Scan the QR code or click it. Thank you!

[![QR code to buy Andries Muylaert a coffee](docs/buymeacoffee-qr.png)](https://www.buymeacoffee.com/AndriesMuylaert)
