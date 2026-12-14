# LAB.54 — protocol identity regression fix

User device evidence: BOOM 3, finish 0x0113, firmware 1.4.38, hardware 00 13 FF FF. Prior code incorrectly treated the first byte of hardware revision 0171 as a device enum and skipped firmware on ID 0.

Use live 01BE/01BF full 16-bit finish, match cached model, and live 0003/0004 firmware before admitting the existing experimental functions. Unknown codes, mismatched model and malformed responses fail closed. Internal numeric profile tags are no longer presented as hardware IDs. Existing model-specific write gates unchanged; no claim of CPP support or of actual device operation from simulation.

Evidence: existing LabIdentity.readColor/readFirmware, LabDiagnostics.hardware; https://github.com/RaphaCrafts/Linux-Ultimate-Ears/blob/main/docs/implementation-protocol.md (Finish detection). Local kotlinc compilation and 25 mock-stream checks passed; exact core blob f8c399fdd896fc6e9998d8da494a2b290660daef. Added Android JUnit regressions. Real speaker validation and full CI still required.
