# HALOJPT

HALOJPT is an independent local companion for Brilliant Labs Halo glasses. Ask follow-up questions about a photo, translate a sign, read an answer on the lens, or hear a spoken reply through Halo. Each wearer signs in with their own eligible ChatGPT account through the official Codex CLI.

## Start on a Mac

1. Install [uv](https://docs.astral.sh/uv/getting-started/installation/) and the [official Codex CLI](https://developers.openai.com/codex/cli/). The tested Codex version is 0.172.0. Use a version that supports `codex exec --ignore-user-config`.
2. Download and extract the [companion ZIP](https://github.com/t1c1/HALOJPT/releases/tag/v0.2.0). From Terminal in the extracted folder, run `zsh "Open HALOJPT.command"`. The launcher calls `codex login` when needed. Choose **Sign in with ChatGPT** and complete OpenAI’s browser sign-in.
3. The launcher opens a private loopback page. Keep the launcher running. Try a typed question or open a JPEG before connecting your glasses.
4. Release the glasses from their current Bluetooth host, wake them, click **Find Halo glasses**, select your device and click **Connect**. Allow Bluetooth access when macOS asks. **Disconnect** releases them for Noa.

## Start on Android

Install the signed HALOJPT APK from the [Android preview release](https://github.com/t1c1/HALOJPT/releases/tag/v0.2.0) on Android 12 or newer. Sign in to the official ChatGPT app, release Halo from its previous Bluetooth host, and choose **Find and connect Halo**. Grant nearby devices access. Take a photo, add a typed or phone-dictated question, and tap **Open in ChatGPT**. Review the attachment and send from ChatGPT. To display a reply, paste or share its text to HALOJPT and select **Read text on lens**. The Android handoff cannot observe when ChatGPT is generating a reply.

## Glasses speakers and icons

Enable **Speech clarity** to reduce bass below 120 Hz and leave about 3 dB of digital peak headroom. Compare the same **Play speaker sample** with the setting on and off at your usual volume. The companion streams 16 kHz mono speech directly to Halo. Android uses the selected phone TTS engine. On the Mac the control is under **Halo speaker settings**. The speaker filter applies only to speech rendered by HALOJPT.

The [lens icon sheet](docs/lens-icons.svg) shows the battery gauge, ready check, microphone, camera, processing indicator, and answer. The Mac animates processing while awaiting a transcription or model answer. Battery readings refresh when the glasses draw a status.

## Use it

- **Photo conversation.** Take one Halo photo or open a JPEG up to 2 MB. Choose **Describe photo**, **Translate to English**, or type a question. Follow-ups reuse the selected photo and the last twelve exchanges. Answers appear in the browser and on the connected lens. **Next page** advances the lens. **New conversation** clears the tab’s transcript and photo.
- **Voice.** Choose **Transcribe eight seconds from Halo**, then review the words and press **Ask**. Local transcription uses the multilingual Whisper tiny model on your computer. First use requires internet access for the model and runtime download. Local recognition can mishear words, especially numbers or names.
- **Tap conversation.** Under **Talk by tapping the glasses**, select **Start tap conversation**. Each tap starts a single question. Speak when you see **SPEAK NOW**. HALOJPT transcribes, asks the question with the current photo and recent context, displays the answer, and arms the next tap. Keep the app tab open. **End tap conversation** releases the button. Select **Speak answers through the Halo speakers** for spoken tap-conversation replies. Select a new photo when the scene changes.
- **Optional OpenAI audio transcription.** To use OpenAI’s hosted audio transcription, set your own `OPENAI_API_KEY` in the launcher environment and choose **OpenAI audio API**. That sends the recorded audio to OpenAI and uses API billing. ChatGPT sign-in and the local speech engine work independently of that key.

## Accounts and privacy

Codex handles credentials on the wearer’s computer using [OpenAI’s sign-in flow](https://developers.openai.com/codex/auth/). HALOJPT does not read tokens or collect passwords. Text and selected images go through Codex using the account’s available access and limits. Conversation history is in the open tab. Each model call uses an ephemeral Codex session and an isolated temporary directory. Provider-side processing follows the account’s settings. The app does not import ChatGPT history, sync to personal ChatGPT threads, or include access to the developer’s private services.

The server binds to loopback on port 4191. The launcher’s private link authorizes local controls. Keep it private. Close the terminal to stop the server. To sign out of Codex on that computer, run `codex logout` (this also signs out other local Codex uses of that credential).

## Optional experimental firmware

The companion uses documented APIs in the existing Halo firmware. Start with that. The [firmware build instructions and patch](firmware/README.md) add a HALOJPT startup wordmark and firmware identity. The signed image is a separate **hardware-untested development artifact**. Starting HALOJPT never installs firmware.

## Compatibility and verification

Preview targets are macOS and Android 12 or newer. Android hardware pairing and ChatGPT sharing require a handset check. Physical device boot, camera/microphone timing, and lens fit still need wearer verification. HALOJPT is independent of OpenAI and Brilliant Labs. The original companion is MIT licensed. Firmware derivatives retain their upstream notices and terms.
