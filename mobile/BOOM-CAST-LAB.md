# BOOM Cast LAB.123
In Android LAB: Settings > BOOM Cast (LAB) > Test LAN or Test WebRTC.
The selected speaker must have a local audio link before the receiver page is opened. The receiver runs in the user's browser, not a native background audio service. Android ultimately selects the audio output; check the Bluetooth media route and stop the test if audio leaves the speaker.
Sender and transport test documentation: https://github.com/trisanghy/trisanghy.github.io/blob/main/ue/CAST.md
Web client: https://trisanghy.github.io/ue/cast.html
LAN is HTTP PCM16 in a trusted local network, requiring a running Mac relay and one-time six-digit pairing per role. WebRTC is a browser proof of concept with manual SDP exchange and optional TURN; no production six-digit Internet pairing or native macOS capture yet.
Only the LAB branch is changed. Physical audio, latency and Internet ICE must be verified on real devices.
