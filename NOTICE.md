# Origin

ModernKnockBack uses the category/profile design requested for the local KnockbackManager project (`me.dw1e.kbm`) as a functional reference. Its Minecraft 1.21.11 event pipeline, modern impulse processing, Folia scheduling and public API are implemented independently for this project. It does not include or modify the legacy plugin or ThePit core.

Minecraft, Paper, Folia, Leaf, ASPaper and KnockbackSync are separate projects; their server/plugin JARs are not bundled in this plugin artifact. Compatibility investigation uses their APIs and local server bytecode, not redistributed server implementations.

## Licensing scope

The [MIT + NO CLAUDE License (MITNC-1.0)](LICENSE) covers the project's own work in this revision and builds made from it. Third-party components and previously distributed copies retain their original terms.

ModernKnockBack 4.3.0 retained the [GNU GPL v3](licenses/GPL-3.0.txt) from the reference project. The prebuilt Loader 1.1.0 in `tools/loader/dist/` also remains under its original terms.

The standalone Loader bundles SnakeYAML 2.2 (Copyright (c) 2008, SnakeYAML) under the [Apache License, Version 2.0](tools/loader/src/main/resources/META-INF/LICENSE-SnakeYAML.txt). Its terms are included in new Loader builds as `META-INF/LICENSE-SnakeYAML.txt`.
