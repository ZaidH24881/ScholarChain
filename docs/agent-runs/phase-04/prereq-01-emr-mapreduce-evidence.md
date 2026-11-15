# Phase 4 prerequisite 1: Hadoop MapReduce on emr-spark-8.0.0

Fetched by the orchestrator with WebFetch on 2026-11-14.

URL: https://docs.aws.amazon.com/emr/latest/ReleaseGuide/emr-spark800-release.html

## Evidence (verbatim from the page)

Applications list ("emr-spark-8.0.0 application versions"):

> This release includes the following applications: AmazonCloudWatchAgent, Delta, Hudi, Iceberg, JupyterEnterpriseGateway, Livy, and Spark.

"Hadoop" is not in that application list.

Components installed ("emr-spark-8.0.0 component versions"):

> | hadoop-mapred | 3.4.2-amzn-1 | MapReduce execution engine libraries for running a MapReduce application. |
> | hadoop-yarn-resourcemanager | 3.4.2-amzn-1 | YARN service for allocating and managing cluster resources and distributed applications. |
> | hadoop-yarn-nodemanager | 3.4.2-amzn-1 | YARN service for managing containers on an individual node. |
> | hadoop-client | 3.4.2-amzn-1 | Hadoop command-line clients such as 'hdfs', 'hadoop', or 'yarn'. |

Default Java versions table:

> | Hadoop | 17, 11, 8 |

Configuration classifications:

> | mapred-site | Change values in the MapReduce application's mapred-site.xml file. | Restarts Hadoop MapReduce-HistoryServer. |
> | mapred-env | Change values in the MapReduce application's environment. | Restarts Hadoop MapReduce-HistoryServer. |

Migration notes:

> **Separate release train** — The release label is emr-spark-8.0.0, not emr-8.0.0. This release focuses on Spark. For Flink, HBase, Phoenix, Tez, Trino, Presto, use EMR 7.x and wait for the future emr-8.0.0 multi-engine release. Pig and Oozie are not included.

## Finding

- The page contains **no explicit sentence** stating that Hadoop MapReduce jobs are supported, unsupported, or deprecated on this release.
- The release **installs** the MapReduce execution engine (`hadoop-mapred` 3.4.2-amzn-1) and YARN, and exposes `mapred-site` and `mapred-env` classifications and a MapReduce-HistoryServer.
- "Hadoop" is **not** listed as a selectable application, and MapReduce is not among the engines the page redirects to EMR 7.x.
- Conclusion: MapReduce is present as an installed component, but AWS documentation for this release does not explicitly affirm support for submitting YARN MapReduce jobs. Whether a `hadoop jar` step runs needs a bounded EMR sample run, or a human ruling on whether to rely on it or keep MapReduce on an EMR 7.x cluster.
- The page shows no statement that the cluster's MapReduce classpath provides scala-library; the Scala 2.13.16 entry is the Spark build's Scala version.
