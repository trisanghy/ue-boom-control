# Magic Button audit (LAB.60)
Sources: https://github.com/RaphaCrafts/Linux-Ultimate-Ears/blob/main/docs/legacy-command-catalog.json
and research/ue-universal-protocol-20261213: research/ue-universal-protocol.json.
0440 MagicButtonNotification; 0441 MagicButtonLEDState; 0443 PowerDownNotification;
0444 GetMagicButtonStatus; 0445 ReturnMagicButtonStatus; 0446 AddPlaylistNotification; 0437 TapNotification.
Static enum names do not establish payload semantics or a subscription command.
Official BOOM 3 documentation describes long-press as preset playlist launch (requires app setup).
No original APK was available for this audit. No verified registration/enable opcode was found.
LAB sends only the existing status query; captures recognized event/status/ACK frames and RX count.
Long frames are consumed without the general 64-byte cap. Unknown payloads remain diagnostic-only.
No inferred LED, playlist, or power-down notification triggers a control write.
