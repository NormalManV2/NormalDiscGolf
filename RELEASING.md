# NormalDiscGolf release and staging guide

## Install or upgrade

| Tested Paper version | Java | Stock pack in the release bundle |
| --- | --- | --- |
| 1.19.4 | 17 | `NormalDiscGolfPack-1.19.4.zip` |
| 1.21.8 | 21 | `NormalDiscGolfPack-1.21.8.zip` |
| 26.3 | 25 | `NormalDiscGolfPack-26.3.zip` |

Put the versioned JAR in `plugins` and start Paper. On a fresh install, use `/ndg admin wizard` to review course defaults, verify pack delivery, and start a short test round.

On an existing server, run `ndg admin backup create` and record the archive filename. Stop the server and keep the previous JAR outside the active plugin folder or rename it with a suffix after `.jar`. Start with one loadable NDG JAR, then run `ndg admin check`, `ndg admin status`, and `ndg admin upgrade check <archive.zip>`. The upgrade check compares saved generated layouts against their backup baselines.

If the server hosts its pack over HTTPS, upload the exact ZIP exported by that server and run `ndg admin wizard verify`. The bundled packs match stock settings. The additional `NormalDiscGolfPack-26.3-native.zip` is for vanilla 26.3 servers with both native shader options enabled. Use the server export whenever the server uses custom models or different pack settings.

To roll back a failed upgrade, stop the server, restore the prior JAR, and restart. If the data needs restoring too, use the backup preview and confirmation workflow with the pre-upgrade archive.

## Hosted release sign-off

- Start the candidate on the allowlisted staging server. Confirm the version in the startup log, verify the HTTPS pack, and review the saved-course upgrade check.
- With at least two native clients, queue a full 18-hole round. Check the lobby roster, aim controls, flight rendering and follow camera. Disconnect once during play and confirm the player returns to the current lie or spectator view.
- Hole out on all 18 holes. Review scores and payouts, then queue **Replay This Layout** or **Roll a New Course** from the summary. For a private rematch, confirm the party's ready check and **Start Now**.
- Export `ndg admin diagnostics` and retain it with any playtest issue. Review failures before publishing the final build.

## Build and package

Build with Java 21. Pass the candidate version explicitly so the plugin descriptor and release filename agree.

```powershell
.\gradlew.bat "-Pversion=1.0.0-rc.2" check shadowJar
.\scripts\Package-Release.ps1 -Version 1.0.0-rc.2
```

The packaging script generates all four stock packs using the candidate JAR and the same exporter a live server uses. It checks the embedded plugin version, pack formats, and shader overlay before writing the bundle and `SHA256SUMS.txt` under `build/releases`. Use `-Offline` if the Gradle dependencies are already cached.
