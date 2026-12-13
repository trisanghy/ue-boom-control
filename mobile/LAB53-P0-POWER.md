# LAB.53 — P0 power and recovery
Base e30d288aa78c5973fadb1255a6b7fc7bc73bb60d; LAB.52 Android and iOS CI run 49162632664 completed successfully.
- UI no longer treats submitted wake or a live volume operation as connection proof; use actual A2DP route or fresh RFCOMM readback.
- A single cancellable wake-read task starts after 1.2 seconds, waits for transport availability, and uses at most three passive RFCOMM reads (existing 5s socket deadline). Stop on connection proof, selection change, timeout or background; resume within original time/budget only. No repeated power writes.
- Invalidate stale volume evidence when an observed route is lost. Clear off intent if the previously disconnected route reconnects after settling. Keep disconnection distinct from proof of physical power-off.
- Existing BLE payload and signer unchanged. No universal physical power-state claim or new physical tests.
- Local Kotlin policy compiled and ran 25 assertions successfully. Source Git blob 6b0893b62ec6cac9dd37bb4eb3dcdb15cb948218. Android integration and JUnit CI separate.
- P0 remaining: automatic native 16/32 step volume, additional verified model identification and hardware state, latency/RAM profiling. P1/P2 deferred.
