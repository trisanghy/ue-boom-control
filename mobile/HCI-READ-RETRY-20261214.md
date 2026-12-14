# LAB.72: HCI read retry regression
User screenshots 12:13: sound-test matched ACK while read status fails with socket closed; EQ reports Lệnh 0003. Reopened and decoded both user HCI reports 11:01:04 and 11:05:55. Latest current RFCOMM decoded counts (overlap earlier capture, not additive):
- 0003 firmware: 11 TX / 8 RX; 3 pairs retransmitted at 500–504 ms.
- 0163 sound query: 7 TX / 5 RX; 2 pairs retransmitted at 500–503 ms.
- 0177 EQ preset: 13 TX / 9 RX; 4 pairs retransmitted.
- 0188 EQ table: 17 TX / 9 RX; 8 pairs retransmitted.
- 01BE identity: 10 TX / 7 RX; 3 pairs retransmitted.
Example current-log relative timestamps: 125.570 TX 02 00 03, 126.070 TX repeat, 126.085 RX 05 00 04 01 04 26, 126.087 TX ACK. 130.046 TX 02 01 63, 130.546 TX repeat, 130.584 RX 03 01 64 00, 130.585 TX ACK. 129.020 TX 02 01 88, 129.520 repeat, 129.530 RX 08 01 89 80 80 80 80 80 01.
Explicit sound toggles 03 01 65 01 and 03 01 65 00 each success ACK. Existing Lab read waits indefinitely until overall socket deadline; no 500 ms second query. LAB.72 shared read-only query retry: first 500ms then one repeat, second 1500ms, ACK expected response, abort partial frame, explicit rejection or socket exception. Existing write/ACK path not replayed. On exact previously identified BOOM3 1.4.38 only, explicit absolute sound toggle allowed even without fresh baseline; independent readback still required. Other model behavior unchanged. EQ retains live identity and verified readback. Source logs predate user's 12:13 failure, so root cause is evidence-backed hypothesis, not hardware confirmation. No personal identifiers committed.
