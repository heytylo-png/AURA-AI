# Starpartment on Android

Open the apartment through More or Dashboard. Select **Import 3D room** and pick the original Nova_V1_Home.html file from Downloads. The app checks both the byte count and SHA-256 of the combined Star, Nova and Pip package. It copies verified content to the app’s private no-backup directory. No ongoing file permission is needed. App updates keep this copy. Clearing app data or uninstalling removes it.

## In the 3D room

- Use the camera button for Nova, Star, the living room, full body or other rooms. Drag to orbit and pinch to zoom. Tap the scene to hide or restore the overlays. Pip also has his own touch interaction.
- Use **+** for reading, the music box, Pip, session history, Star chat and leaving the apartment. **More options** includes routines, voices, lighting, offline scenes, object controls, apartment settings and Classic.
- Android Back first handles the open sheet, hidden controls or Pip. Otherwise it returns to More. Setup and the classic room retain the normal navigation bar.
- Offline commands are under **+ → More options → Offline scenes and commands**. They stay on the device. Camera selection has no effect on the recipient of a message.

## Optional Nova service

Choose **Enable Chat with Nova** and turn on the switch in apartment settings. Return to the apartment and use **Message Nova** at the bottom of the scene. Tap the arrow to send. Each submission is a single independent turn via the existing authenticated Aura relay. Its OpenAI key stays on the server. The device sends the typed prompt and a limited snapshot of Nova's activity. Automatic routines never request a paid reply. Cancel stops waiting and discards the reply. A request already sent may still be billed.

## Checking a change

1. With chat off, open the 3D room and check that the setup button reaches the Nova switch. Test the camera, a drag, a pinch, a visit to Pip, and the reading and music box controls.
2. With chat enabled, check that a draft survives opening and closing the camera sheet. Send a message, then check its caption and history. Test cancel and retry. Make sure the keyboard leaves Send reachable.
3. Check that Back closes nested controls in order, the classic room keeps its navigation and the imported room survives an update.
4. Open **+** and **Camera** in portrait, then rotate with each sheet open. Repeat with the keyboard up. Check that Close stays visible and the last option scrolls into reach. At 360 × 697 with a simulated zero viewport height and an intact fixed room, the title, camera button and both menus should still be usable.

## New private room versions

Keep the character data out of source control and public releases. Review the new self-contained room, its local CSP compatibility, message contract and permissions, then update the pinned size and digest in ApartmentPack. Supply the matching file privately. The app rejects unrecognized pages before running any script.
