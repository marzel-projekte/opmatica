# OPMatica

Client-side Fabric mod for Minecraft 1.21.11, an unofficial add-on for Litematica on OPSUCHT.
https://modrinth.com/mod/opmatica

## Build

You need Java 21. The build looks for Litematica 0.26.3 and MaLiLib 0.27.8 in a LabyMod mods folder (see `build.gradle`).
Without them it downloads newer ones from Modrinth. Those need Loom 1.16 and Gradle 9.4: change `1.15-SNAPSHOT` to
`1.16-SNAPSHOT` in `build.gradle` and run `gradle build` with Gradle 9.4. The jar is then in `build/libs`.

Your own builds are not signed. They work, but OPMatica installs only signed files as an automatic update.

## License

GPL-3.0-only, see `LICENSE.txt`. Parts by others: `src/main/resources/assets/opmatica/licenses/notice.txt`.
