# Star

A talking voice assistant for Android with an animated painted face.

## Getting it on your phone
1. Open **Releases** on this repo's page (or go to `/releases/latest`) on your phone.
2. Download **Star.apk** and open it. If asked, allow installs from your browser.
3. Open Star and allow the microphone, contacts, SMS, phone and calendar permissions. If Android blocks SMS, go to Settings, Apps, Star, tap the three dots, and choose Allow restricted settings.
4. Tap the gear and paste a free Google Gemini key (from aistudio.google.com/apikey). A paid Claude key also works.
5. Say "Hey Star" and talk. She waits until you stop talking before she answers, and you can talk over her ("hush", "wait", or just start talking) to cut her off. She listens while she's open on screen; tap her face if it's too noisy. When the screen turns off she stops listening, so she doesn't drain the battery.

Every change pushed to `main` builds a new Star.apk automatically. Installing it updates the app in place.

## What it does
- Tap the mic and talk. Star answers out loud using Google Gemini (free) or Claude, and her face glows and her lips move.
- **Texts:** reads your texts and sends new ones. Always reads the message back and asks before sending.
- **Calls:** "call Dave" dials straight away.
- **Alarms and timers:** "wake me at 6:30 on weekdays", "set a 20 minute timer".
- **Calendar and reminders:** "what's coming up this week?", "put the Smith job on Thursday at 8", "remind me at 4 to call the supplier". The phone notifies you before things start.
- **Web search:** news, weather, scores, prices, store hours, anything current, through Google Search on the free key.
- **Shows you things:** "show me pictures of...", "pull up directions to...", videos and web pages open on screen.
- **Camera:** tap the camera (or say "take a picture") and Star reads it. At Lowe's, snap price tags and she adds each item, price and quantity to the job's list with a running total.
- **Contacts:** "text Mom" or "call Dave" uses your phone's contacts.
- **Notes and job lists:** one note per job ("Smith kitchen"), add or remove materials by voice, and "pull up the Smith job" shows it on screen.
- **Privacy filter:** bank, credit card, payment-app and security-code texts are never sent to the AI. Star only tells you one arrived. Long account or card numbers are hidden in everything else.
- **Learns you:** remembers lasting things you tell her. You can see and remove what she knows in settings.
- **Updates:** settings has a "Check for updates" button that downloads and installs the newest build.

Tap the gear in the top corner for settings.
