# Maintenance windows — portable side channel (Wave 3)

Status: partial API only; **not** embedded in TGWB v5.

Device-local maintenance rows remain in `MaintenanceWindows` SharedPreferences and
are excluded from `TargetBackupCodec` snapshots so v5 readers stay unchanged.

`MaintenancePortableCodec` (`tgwatch.maintenance.v1`) defines an optional export
string that can travel beside a backup (manual copy, future companion file, etc.)
without bumping `formatVersion`. Encoding mirrors the per-target row format already
used locally.

Full portable maintenance inside TGWB requires the v6 design in
[2026-10-19-retention-and-maintenance-design.md](2026-10-19-retention-and-maintenance-design.md);
do not add maintenance fields to v5 JSON.