# iOS 0.3.14 — Android dashboard and lab protocol port
Sources: mobile 7b6eab3b02d8e0c48ff15e351f083882be74d283, lab 0a2acd51f4a60e349acf22e8b88c895a7458e092.
Active BLE: verified power, battery, name, model/finish catalog, read-only device information.
Legacy SPP opcode and ACK catalog is offline only: iOS lacks the Android bonded RFCOMM socket. EQ, direct speaker volume, sound, grouping, standby and Magic Button require a verified iOS transport before exposing writes.
Main dashboard follows production Android order: settings/status/battery, speaker, route/name/power, media, output volume. Apple Music only; no claim of cross-app control, microphone spectrum or background scheduling.
Existing battery history, updater, artwork and scan/verification behavior retained. Physical speaker tests required.
