package scholarchain.spark

import org.apache.spark.sql.{DataFrame, SparkSession, functions as F}
import scholarchain.core.*

/**
 * Job 11 inside the run ([[Export]]): writes every export table, validates the export, and writes
 * one validated load manifest per target.
 *
 * Validation:
 *   - a bounded sample of every contract table (`validationSampleSize` rows, the first by key) is
 *     converted to its core record, encoded and decoded with the core JSON codec, and validated
 *     with the core validator;
 *   - every table gets full-table aggregation checks: the row count from the files equals a Spark
 *     count, the key is unique, and required columns are never null;
 *   - referential checks: AUTHORED, COAUTHORED_WITH, PUBLISHED_IN, and HAS_TOPIC endpoints exist as
 *     nodes, and every community membership has a metrics row in its window;
 *   - every exported path result and hop is validated, and `PathEvidence.errors` must be empty for
 *     every exported path (bounded: one row per benchmark pair and window);
 *   - every loader-ready JSON Lines table (the `DYNAMODB` and `S3_VECTORS` entries) has as many
 *     lines as its Parquet table has rows, and its first `validationSampleSize` lines decode
 *     strictly with the core codec of the record kind and pass the core validator;
 *   - each load manifest is validated with the core validator, and the run's manifest set with
 *     `LoadManifest.runSetErrors`; every error is an invariant failure of the run.
 *
 * '''Load manifests (Phase 11, ruling 3 and B03-1).''' The manifests are `load-manifest-v3.1`: each
 * carries the run ID and the run's expected rows per serving store (`StoreCounts`: the sums of the
 * entries' `rowCount` in the `NEPTUNE`, `DYNAMODB`, and `S3_VECTORS` manifests, all counted from
 * the exported files), identical in every manifest of the run. This job only '''prepares''' them
 * ([[Output.manifests]]); it writes none. [[SparkGraphJob]] writes `_run-summary.json` first and
 * then calls [[writeManifests]] only when the run has no invariant failure, so a run with an
 * invariant failure (for example a component, cluster, or peeling cap reached, or a failed export
 * check) has no load manifest at all and cannot be loaded, and any load manifest on disk always has
 * a run summary next to it.
 */
object ExportJob:

  /** Directory of the load manifests below the export root. */
  val ManifestDir: String = "manifests"

  /**
   * The manifest file of `target` below the export root, for example `manifests/s3-vectors.json`.
   */
  def manifestPath(target: LoadTarget): String =
    s"$ManifestDir/${target.wire.toLowerCase.replace('_', '-')}.json"

  /** A validated load manifest that is not yet written, and its path below the export root. */
  final case class PreparedManifest(target: LoadTarget, path: String, manifest: LoadManifest)

  /**
   * @param manifests
   *   the run's load manifests in `LoadTarget.all` order, prepared and validated but not written;
   *   see [[writeManifests]]
   */
  final case class Output(
      sections: Vector[(String, ujson.Value)],
      failures: Vector[(String, Long, String)],
      plans: Vector[(String, String)],
      manifests: Vector[PreparedManifest]
  )

  /** The expected rows per serving store: the sums of the entries' `rowCount` per target. */
  def expectedCounts(entries: Map[LoadTarget, Vector[LoadManifestEntry]]): StoreCounts =
    def rows(t: LoadTarget): Long = entries.getOrElse(t, Vector.empty).map(_.rowCount).sum
    StoreCounts(rows(LoadTarget.Neptune), rows(LoadTarget.DynamoDb), rows(LoadTarget.S3Vectors))

  /**
   * Write the prepared manifests below `exportRoot` (never replacing a file) and return their paths
   * relative to the export root. The caller writes the run summary first and calls this only for a
   * run without invariant failures.
   */
  def writeManifests(
      spark: SparkSession,
      exportRoot: String,
      outputPartitions: Int,
      manifests: Vector[PreparedManifest]
  ): Vector[String] =
    val writer = new TableWriter(spark, exportRoot, outputPartitions)
    manifests.map { p =>
      writer.writeText(p.path, Json.encodePretty(p.manifest))
      p.path
    }

  private def num(n: Long): ujson.Value = ujson.Num(n.toDouble)

  def run(
      spark: SparkSession,
      ctx: RunContext,
      exportRoot: String,
      runManifestHash: String,
      sources: Export.Sources,
      pathExclusions: DataFrame
  ): Output =
    val spec     = ctx.spec
    val ew       = new ExportWriter(spark, exportRoot, spec.outputPartitions)
    val failures = Vector.newBuilder[(String, Long, String)]
    def fail(code: String, n: Long, detail: String): Unit = failures += ((code, n, detail))

    // The export tables are written and validated one at a time, in plan order, on the calling
    // thread (one Spark job after another). Concurrent driver-side jobs were tried in work order 05
    // and removed in repair 02: they saved no test time, and a run that used them thrashed on
    // execution memory next to the persisted and checkpointed tables of jobs 1-10.
    runWith(spark, ctx, exportRoot, runManifestHash, sources, pathExclusions, ew, fail)
      .copy(failures = failures.result())

  private def runWith(
      spark: SparkSession,
      ctx: RunContext,
      exportRoot: String,
      runManifestHash: String,
      sources: Export.Sources,
      pathExclusions: DataFrame,
      ew: ExportWriter,
      fail: (String, Long, String) => Unit
  ): Output =
    val spec    = ctx.spec
    val planned = Export.plan(sources, ctx)
    val plans   = planned
      .find(_.name == "metrics/researcher-metrics")
      .map(p => "job11-export-researcher-metrics" -> Plans.formatted(p.df))
      .toVector
    val written =
      planned.map(p => p -> ew.parquet(p.name, s"parquet/${p.name}", p.df, p.keys, p.partitionBy))
    def frame(name: String): DataFrame =
      ew.frame(written.find(_._1.name == name).getOrElse(throw new IllegalStateException(name))._2)

    // ---- loader-ready JSON Lines (DYNAMODB and S3_VECTORS) --------------------------------------
    // One JSON Lines copy per DynamoDB or summary table, written from the Parquet table read back.
    val loadReady = written.flatMap { (p, e) =>
      Export.loadPath(p).map(path => (p, e, ew.jsonLines(path, path, e, p.keys)))
    }

    // ---- Neptune CSV ---------------------------------------------------------------------------
    val graphEdges = Map(
      EdgeType.Authored       -> frame("edges/authored"),
      EdgeType.CoauthoredWith -> frame("edges/coauthored-with"),
      EdgeType.PublishedIn    -> frame("edges/published-in"),
      EdgeType.HasTopic       -> frame("edges/has-topic")
    )
    val neptune =
      Export.neptune(sources, frame("nodes/graph-nodes"), graphEdges, spec.summaries).map {
        (name, label, role, df, key, header) =>
          (label, role, header, ew.neptuneCsv(name, name, df, Seq(key), header))
      }

    // ---- validation ----------------------------------------------------------------------------
    // A table with at most `validationSampleSize` rows (by its footers) is read once and checked in
    // full on the driver (bounded by the cap); a larger one gets the full-table aggregation and the
    // first `validationSampleSize` rows by key.
    val cap     = spec.validationSampleSize
    val checked = written.map { (p, e) =>
      val df       = ew.frame(e)
      val keyNames = p.partitionBy ++ p.keys
      val validate = p.recordKind.map(k => ContractRows.byFamily(k.family))
      val (rows, keys, nulls, sampled, errors) =
        if e.rows <= cap then
          // Bounded: at most `validationSampleSize` rows.
          val all = df.collect().toVector
          (
            all.size.toLong,
            all.map(r => keyNames.map(k => r.get(r.fieldIndex(k)))).distinct.size.toLong,
            all.count(r => p.required.exists(c => r.isNullAt(r.fieldIndex(c)))).toLong,
            if validate.isDefined then all.size else 0,
            validate.fold(Vector.empty[String])(v => all.flatMap(v))
          )
        else
          val required = p.required.map(c => F.sum(F.when(F.col(c).isNull, 1L).otherwise(0L)))
          // Bounded: one row.
          val agg = df
            .agg(
              F.count(F.lit(1)).as("rows"),
              (Seq(F.count_distinct(F.struct(keyNames.map(F.col)*)).as("keys")) ++
                required.zipWithIndex.map((c, i) => c.as(s"null$i")))*
            )
            .collect()
            .head
          val nullSum = p.required.indices
            .map(i => Option(agg.get(2 + i)).fold(0L)(_.asInstanceOf[Long]))
            .sum
          val (n, errs) =
            validate.fold((0, Vector.empty[String]))(v => ContractRows.sample(df, keyNames, cap, v))
          (agg.getLong(0), agg.getLong(1), nullSum, n, errs)
      val tableFailures = Vector(
        (
          s"EXPORT_ROW_COUNT_MISMATCH:${p.name}",
          math.abs(rows - e.rows),
          "file footers vs rows read"
        ),
        (s"EXPORT_DUPLICATE_KEY:${p.name}", rows - keys, s"duplicate ${keyNames.mkString(",")}"),
        (s"EXPORT_NULL_REQUIRED:${p.name}", nulls, s"nulls in ${p.required.mkString(",")}"),
        (
          s"EXPORT_CONTRACT_INVALID:${p.name}",
          errors.size.toLong,
          errors.take(5).mkString(" | ")
        )
      )
      val json = p.name -> ujson.Obj(
        "recordSchemaVersion" -> p.recordKind.fold(ujson.Str("spark-internal"): ujson.Value)(k =>
          ujson.Str(k.current)
        ),
        "rows"          -> num(rows),
        "sampled"       -> sampled,
        "errors"        -> errors.size,
        "duplicateKeys" -> num(rows - keys),
        "requiredNulls" -> num(nulls)
      )
      (json, tableFailures)
    }
    checked.flatMap(_._2).foreach(fail.tupled)
    val validation = checked.map(_._1)

    // Loader-ready tables: the line count equals the Parquet row count, and the first
    // `validationSampleSize` lines (file path order) decode strictly with the core codec of the
    // record kind and pass its validator. Bounded: at most `validationSampleSize` lines per table.
    val loadValidation = loadReady.map { (p, e, j) =>
      val decode = ContractRows.jsonLineByFamily(p.recordKind.get.family)
      val lines  = ew.sampleLines(j, cap)
      val errors = lines.zipWithIndex.flatMap { (l, i) =>
        decode(l).fold(
          m => Vector(s"line $i: core decoding failed: $m"),
          _._2.map(s => s"line $i: $s")
        )
      }
      fail(s"EXPORT_LOAD_ROW_COUNT_MISMATCH:${j.name}", math.abs(j.rows - e.rows), "lines vs rows")
      fail(
        s"EXPORT_LOAD_CONTRACT_INVALID:${j.name}",
        errors.size.toLong,
        errors.take(5).mkString(" | ")
      )
      j.name -> ujson.Obj(
        "tableName"   -> p.name,
        "rows"        -> num(j.rows),
        "parquetRows" -> num(e.rows),
        "files"       -> j.fileCount,
        "sampled"     -> lines.size,
        "errors"      -> errors.size
      )
    }

    // Referential checks in one Spark job: every endpoint `(check, node type, id)` anti-joined with
    // the graph nodes, plus memberships without a metrics row, counted per check.
    val nodes = frame("nodes/graph-nodes").select(F.col("nodeType"), F.col("nodeId").as("id"))
    def endpoints(check: String, t: EdgeType, col: String, node: NodeType): DataFrame =
      graphEdges(t).select(
        F.lit(check).as("check"),
        F.lit(node.wire).as("nodeType"),
        F.col(col).as("id")
      )
    val dangling = Seq(
      endpoints("AUTHORED_FROM", EdgeType.Authored, "fromId", NodeType.Researcher),
      endpoints("AUTHORED_TO", EdgeType.Authored, "toId", NodeType.Work),
      endpoints("COAUTHORED_FROM", EdgeType.CoauthoredWith, "fromId", NodeType.Researcher),
      endpoints("COAUTHORED_TO", EdgeType.CoauthoredWith, "toId", NodeType.Researcher),
      endpoints("PUBLISHED_IN_FROM", EdgeType.PublishedIn, "fromId", NodeType.Work),
      endpoints("PUBLISHED_IN_TO", EdgeType.PublishedIn, "toId", NodeType.Venue),
      endpoints("HAS_TOPIC_FROM", EdgeType.HasTopic, "fromId", NodeType.Work),
      endpoints("HAS_TOPIC_TO", EdgeType.HasTopic, "toId", NodeType.Topic)
    ).reduce(_ union _)
      .join(nodes, Seq("nodeType", "id"), "left_anti")
      .select("check")
      .union(
        frame("communities/membership")
          .join(
            frame("metrics/researcher-metrics").select("windowName", "researcherId"),
            Seq("windowName", "researcherId"),
            "left_anti"
          )
          .select(F.lit("MEMBERSHIP_NO_METRICS").as("check"))
      )
    // Bounded: one row per failing check.
    val danglingCounts = dangling
      .groupBy("check")
      .agg(F.count(F.lit(1)).as("n"))
      .collect()
      .map(r => r.getString(0) -> r.getLong(1))
      .toMap
    val refs = Seq(
      "AUTHORED_FROM",
      "AUTHORED_TO",
      "COAUTHORED_FROM",
      "COAUTHORED_TO",
      "PUBLISHED_IN_FROM",
      "PUBLISHED_IN_TO",
      "HAS_TOPIC_FROM",
      "HAS_TOPIC_TO",
      "MEMBERSHIP_NO_METRICS"
    ).map(k => k -> danglingCounts.getOrElse(k, 0L))
    refs.foreach((k, n) => fail(s"EXPORT_DANGLING_$k", n, "export endpoint without a node or row"))

    val (pathCount, pathErrors) =
      Export.pathEvidenceErrors(frame("paths/path-results"), frame("paths/path-hops"))
    fail("PATH_EVIDENCE_INVALID", pathErrors.size.toLong, pathErrors.take(5).mkString(" | "))
    // Bounded: one row per exclusion reason.
    val exclusions = pathExclusions
      .groupBy("exclusion")
      .agg(F.count(F.lit(1)).as("n"))
      .collect()
      .map(r => r.getString(0) -> num(r.getLong(1)))
      .sortBy(_._1)

    // ---- load manifests ------------------------------------------------------------------------
    val contract = written.collect {
      case (p, e) if p.recordKind.isDefined => (p, e, p.recordKind.get)
    }
    val entries = Map(
      LoadTarget.Neptune -> neptune.map { (label, role, _, e) =>
        val kind =
          if role == GraphElementRole.Node then RecordKind.GraphNode else RecordKind.GraphEdge
        Export.entry(e, kind, neptune = Some(NeptuneLoadSpec(role, label)))
      },
      // DYNAMODB and S3_VECTORS entries point at the JSON Lines copies; the table name and the
      // logical hash are those of the Parquet table in the S3 manifest.
      LoadTarget.DynamoDb -> loadReady.collect {
        case (p, _, j) if p.dynamo.isDefined =>
          val (table, pk, sk) = p.dynamo.get
          Export.entry(
            j,
            p.recordKind.get,
            dynamo = Some(DynamoDbLoadSpec(table, pk, sk)),
            tableName = Some(p.name)
          )
      },
      LoadTarget.S3Vectors -> loadReady.collect {
        case (p, _, j) if p.vectors.isDefined =>
          Export.entry(
            j,
            p.recordKind.get,
            tableName = Some(p.name),
            vectors = Some(
              S3VectorsLoadSpec(
                p.vectors.get,
                "summaryId",
                "text",
                "contentHash",
                Export.VectorMetadataFields
              )
            )
          )
      },
      LoadTarget.S3 -> contract.map((_, e, k) => Export.entry(e, k))
    )
    // Prepared and validated here, written by the caller after the run summary (see the object
    // documentation). A validation error is an invariant failure, so the run is not loadable.
    val counts   = expectedCounts(entries)
    val prepared = LoadTarget.all.toVector.map { target =>
      val m      = Export.manifest(target, entries(target), runManifestHash, ctx, counts)
      val errors = Export.manifestErrors(m)
      fail(
        s"LOAD_MANIFEST_INVALID:${target.wire}",
        errors.size.toLong,
        errors.take(5).mkString("; ")
      )
      PreparedManifest(target, manifestPath(target), m)
    }
    val setErrors = LoadManifest
      .runSetErrors(prepared.map(_.manifest))
      .map(e => s"${e.path}: ${e.message}")
    fail("LOAD_MANIFEST_RUN_SET_INVALID", setErrors.size.toLong, setErrors.take(5).mkString("; "))
    val manifests = prepared.map { p =>
      val m = p.manifest
      p.target.wire -> ujson.Obj(
        "path"       -> s"${Export.ExportDir}/${p.path}",
        "manifestId" -> m.manifestId,
        "entries"    -> m.entries.size,
        "rows"       -> num(m.entries.map(_.rowCount).sum),
        "files"      -> num(m.entries.map(_.fileCount).sum)
      )
    }

    val tableSummary = (written.map(_._2) ++ neptune.map(_._4) ++ loadReady.map(_._3)).map { e =>
      ujson.Obj(
        "name"               -> e.name,
        "path"               -> s"${Export.ExportDir}/${e.path}",
        "format"             -> e.format.wire,
        "partitionColumns"   -> ujson.Arr.from(e.partitionColumns.map(ujson.Str(_))),
        "rows"               -> num(e.rows),
        "files"              -> e.fileCount,
        "bytes"              -> num(e.files.map(_.bytes).sum),
        "fileContentHash"    -> e.fileContentHash,
        "logicalContentHash" -> e.logicalContentHash,
        "logicalHashVersion" -> e.logicalHashVersion,
        "readPartitions"     -> e.location.fold(ujson.Null: ujson.Value)(_ =>
          ujson.Num(ew.frame(e).javaRDD.getNumPartitions.toDouble)
        )
      )
    }
    val neptuneHeaders = neptune.map((label, _, header, e) =>
      e.name -> ujson.Obj("label" -> label, "header" -> header.mkString(","))
    )
    Output(
      Vector(
        "export" -> ujson.Obj(
          "exportRoot"         -> Export.ExportDir,
          "runManifestHash"    -> runManifestHash,
          "tables"             -> ujson.Arr.from(tableSummary),
          "neptuneHeaders"     -> ujson.Obj.from(neptuneHeaders),
          "validation"         -> ujson.Obj.from(validation),
          "loadReadyJsonLines" -> ujson.Obj(
            "writerOptions" -> ujson.Obj.from(
              ExportWriter.JsonOptions.toSeq.sorted.map((k, v) => k -> ujson.Str(v))
            ),
            "tables" -> ujson.Obj.from(loadValidation)
          ),
          "referentialChecks" -> ujson.Obj.from(refs.map((k, n) => k -> num(n))),
          "pathEvidence"      -> ujson.Obj(
            "exportedResults" -> pathCount,
            "errors"          -> pathErrors.size
          ),
          "pathExclusions" -> ujson.Obj.from(exclusions),
          "loadManifests"  -> ujson.Obj.from(manifests),
          "expectedCounts" -> ujson.Obj(
            "neptune"   -> num(counts.neptune),
            "dynamoDb"  -> num(counts.dynamoDb),
            "s3Vectors" -> num(counts.s3Vectors)
          )
        )
      ),
      Vector.empty, // failures are recorded through `fail` and added by `run`
      plans,
      prepared
    )
