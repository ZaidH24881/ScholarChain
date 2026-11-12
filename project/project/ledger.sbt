// Meta-build wiring: compile the single version ledger project/Versions.scala
// into the meta-build as well, so that project/plugins.sbt can read plugin
// versions from it instead of repeating them as literals.
Compile / unmanagedSources += baseDirectory.value.getParentFile / "Versions.scala"
