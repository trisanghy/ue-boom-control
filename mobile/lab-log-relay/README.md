# Private BOOM battery log relay (LAB only)

The Android app sends batches of ten research samples to an explicitly paired HTTPS endpoint. It keeps the exact pending payload across restarts and deletes only rows covered by a SHA-256 storage receipt. The local normal battery history is not touched. The relay is a durable private inbox, **not a ChatGPT conversation API**; receiving a batch does not mean ChatGPT has read it.

Run on a Mac or other trusted host with Python 3:
```
python3 relay.py serve
```
Expose loopback port 8765 only via a private HTTPS reverse proxy (e.g. Tailscale Serve with access limited to your own devices). Do not expose the plaintext port on the public Internet. Then run:
```
python3 relay.py pair --url https://YOUR-PRIVATE-HOST/v1/batches
```
Enter the displayed URL and private token in LAB > Quản lý pin > Nhật ký nghiên cứu pin > Cài đặt nơi nhận log. Do not publish the token or place it in Git. The app stores it in app-private preferences (backup disabled). Keep the relay running to receive batches. Export stored data locally with:
```
python3 relay.py export
```
Optional: `--since UNIX_SECONDS` limits export. Relay database is private and retained on the host; make backups as needed. It does not automatically forward to ChatGPT; a separately configured private delivery/analysis integration is needed. Do not use the unrelated IPTV database, a public GitHub issue, or an OpenAI API key in the APK.

Test the durable receipt and deduplication:
```
python3 -m unittest test_relay.py
```
