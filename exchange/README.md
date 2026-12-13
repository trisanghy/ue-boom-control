# BOOM LAB exchange
Public technical telemetry only. Do not commit secrets, names, serials, MACs or song names.

logs/<channel>/<batch-id>.txt: device uploads ten samples.
results/<channel>/<task-id>.txt: device test results.
tasks/<channel>.json: opt-in declarative task, unique id, expires_epoch_ms within one hour, action battery_pair/read_volume/probe_suite/volume_step. Optional gap_ms 0/200/500/1000 and reverse; volume_step target31 0..12, max two steps, separate opt-in. No arbitrary code. Device must be foreground and connected. Do not create tasks until the user pairs a channel. See LAB branch documentation.
