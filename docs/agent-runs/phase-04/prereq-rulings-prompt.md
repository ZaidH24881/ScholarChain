Rulings on the prerequisites:

MapReduce stays on emr-spark-8.0.0 provisionally, based on the hadoop-mapred and YARN components in the release guide. The first EMR smoke run must prove a hadoop job jar runs; the fallback is EMR 7.x for the Hadoop jobs. Record this as a carry-over to the infrastructure phase, along with the possible scala-library classpath conflict (mapreduce.job.user.classpath.first).
Accept build-engineer’s finding that LocalJobRunner needs no extra test dependencies, conditional on hadoop-engineer’s Phase 4 local integration tests running real jobs through it. If they need more dependencies, route that to build-engineer.
I verified the jar contents myself: docs/agent-runs/phase-04/human-jar-hadoop.txt and human-jar-spark.txt.
The awk false positive joins the guard false-positive carry-over.
Do not commit. Next I will send the Phase 4 work order.
