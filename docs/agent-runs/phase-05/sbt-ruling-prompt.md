Ruling: option 1, with these conditions.

Agents use narrow sbt tasks only (for example core/test or entityResolution/test), each within the time limit, and report the narrow result. They report BLOCKED-ON pending the full check rather than COMPLETE.
Only you run the full sbt check, letting it go to the background and waiting for its completion notice without polling. Accept work only on [success] with the marker newer than every changed file.
Never run two sbt processes at once, including narrow tasks while a full check is running.
Right now I am running a timed full sbt check in my own terminal (output: docs/agent-runs/phase-05/human-sbt-check-wo02.txt). Do not start any sbt until I report it has finished.
After that: send the domain-engineer repair for the EntityResolutionConfigSuite failure (non-integer llm-max-calls must be rejected by both loaders, including 1.0 in a config file). Then use the build-engineer agent to measure per-suite test times from the existing test reports and propose how to get the full sbt check under 5 minutes without removing or weakening any test (parallel forks across projects, test JVM heap, right-sizing oversized fixtures). Report the proposal and stop for my ruling. Do not commit.
