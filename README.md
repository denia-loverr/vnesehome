# vnesehome

Personal homes for Paper and Folia with instant cross-world teleportation, searchable icons and SQLite or MySQL storage.

Build with Java 25 and `gradle build`. Copy `build/libs/vnesehome-1.0.jar` into `plugins/`. SQLite is the default. Set up MySQL in `database.yml` if needed. ViaVersion enables client detection for inventory menus on clients older than 1.21.6.

| Command | Action |
| --- | --- |
| `/home` or `/homes` | Manage homes and choose icons. |
| `/home <name or slot>` | Teleport to a saved location. |
| `/sethome [name or slot]` | Save the current location. |
| `/delhome <name or slot>` | Confirm deletion. |
| `/renamehome <slot> <new name>` | Rename a home. |
| `/homegui` | Open the inventory UI with `vnesehome.admin.gui`. |

Players get three homes by default. Use `vnesehome.limit.<number>` to set a quota up to 100. `vnesehome.limit.unlimited` grants all 100 slots.

[MIT License](LICENSE)
