My Java 17 timed full sbt check finished (docs/agent-runs/phase-05/human-sbt-check-wo02-jdk17.txt): 11 min 47 s wall time at only 35% CPU. contracts 4/4, hadoop 106/106, adversarial 45/45 all pass; the only failure is core’s EntityResolutionConfigSuite. sbt may run again.

Start work order 03 (domain-engineer repair) now, as written.
Start work order 04 (build-engineer timing proposal, read-only) in parallel. Note: the low CPU suggests time is spent waiting, not computing. Check specifically for Hadoop client polling in local test jobs (mapreduce.client.completion.pollinterval defaults to 5000 ms; mapreduce.client.progressmonitor.pollinterval to 1000 ms) and for DEBUG-level logging from Hadoop in tests. Route each proposed change to its owner (hadoop-engineer for hadoop test configuration, test-engineer for tests/adversarial, build-engineer for build or logging configuration). No test removed or weakened.
Your full sbt check will exceed the 600-second limit until the timing fix lands; per my ruling, let it go to the background and wait for the completion notice. One sbt at a time.
Do not commit.
