# Desktop continuity contract for the Windows 1.9.2 development line

This describes the local source and the shared household v1 protocol. The distributed
installer has an incomplete build record. Reconfirm this contract against a matched
installer and a compatible server before making cross-device claims.

## What follows a signed-in profile

| Record | Desktop behavior | Scope |
|---|---|---|
| Progress | Upload and apply advances, rewinds and deletions. A local poster fill keeps the existing playback revision. | One active bookmark per profile and media ID. Season and episode travel in the payload. Separate editions or multiple simultaneous episode positions require distinct IDs. |
| Library | Read and write history, watchlist entries and removals. Hiding an item in Continue Watching preserves the bookmark. | The account and profile must match. |
| Profiles | Transfer the name, avatar, rating and protection state. A child profile change can arrive while a different profile is active. | Active profile selection and adult unlock stay on the device. Parent controls and PIN exchange use separate authorized services. |
| Preferences | Transfer only the entries allowed by AccountSettingsSyncPolicy. These include language, playback preferences and default recording durations. | Profile-specific keys use `profilepref_v1`. Recording files, machine paths and audio output device choices stay local. |
| SIMKL | Import the connected profile's activity and library changes. Reconcile removals for importer-owned entries. | This requires a separate connection. The household ledger and SIMKL each have their own sync status and retry action. |

HouseholdSyncService uses `household_v1:<profile>:<kind>:<id>` under the authenticated
account. The latest edit revision wins. A deletion wins an equal-revision tie. Pending
library edits are stored in the account ledger for retry. The ledger also carries
selected navigation settings and request-site links. It contains no recording bytes,
local file paths for recordings, live channel favorites or live channel recents.

## Regression scope

Run the desktop tests for HouseholdRevisionTest, HouseholdSyncServiceTest,
HouseholdConflictPolicyTest, FamilyCloudSyncTest and SimklSyncServiceTest. They exercise
independent local clients against synthetic endpoints. A household acceptance check
also needs two matching signed clients, an authorized test account, a production-compatible
test service and a fresh reader. Verify an advance, rewind, deletion and child profile
change in both directions. Check the other profile and a cold restart after each edit.
