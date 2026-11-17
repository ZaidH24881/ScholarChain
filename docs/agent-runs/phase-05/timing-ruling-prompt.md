Rulings:

Yes, send work orders 02 and 03 to code-reviewer now. It runs no sbt, so it can go in parallel.
Work order 04: approve P1a (hadoop-engineer), P1b (test-engineer), and P3 (build-engineer); hold P2 and P4 until measured; reject P5–P7. Send the three as separate work orders, each running only narrow sbt tasks, one sbt at a time. Then run one full sbt check and report the measured wall time. If it is under 5 minutes, P2 and P4 are dropped.
Also give build-engineer the JDK guard from earlier: the build fails fast with a clear message if sbt runs on any JDK other than 17.
Do not commit.
