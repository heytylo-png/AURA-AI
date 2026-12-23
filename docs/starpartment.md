# Starpartment on Android

Open the apartment through More or Dashboard. Select **Import 3D room** and pick the original Nova_V1_Home.html file from Downloads. The app checks both the byte count and SHA-256 of the combined Star, Nova and Pip package. It copies verified content to the app’s private no-backup directory. No ongoing file permission is needed. App updates keep this copy. Clearing app data or uninstalling removes it.

The classic room is available before setup and from **Classic** afterwards. Open **Star chat** for the usual Aura conversation. Offline activities, device speech, and included recordings work without enabling Nova’s online service.

## Optional Nova service

In Settings, enable **Chat with Nova** under the apartment section. Reopen the room, choose the **Nova** tab and send a message. Each submission is a single independent turn via the existing authenticated Aura relay. Its OpenAI key stays on the server. The device sends the typed prompt and a limited snapshot of Nova's activity. Automatic routines never request a paid reply. Cancel stops waiting and discards the reply. A request already sent may still be billed.

## New private room versions

Keep the character data out of source control and public releases. Review the new self-contained room, its local CSP compatibility, message contract and permissions, then update the pinned size and digest in ApartmentPack. Supply the matching file privately. The app rejects unrecognized pages before running any script.
