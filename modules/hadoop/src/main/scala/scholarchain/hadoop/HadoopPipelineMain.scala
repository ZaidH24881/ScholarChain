package scholarchain.hadoop

import org.apache.hadoop.conf.{Configuration, Configured}
import org.apache.hadoop.fs.Path
import org.apache.hadoop.util.{Tool, ToolRunner}
import scholarchain.core.SourceType
import scholarchain.core.config.ConfigLoader

/**
 * Cluster entry point of the job jar (`hadoop jar scholarchain-hadoop-assembly-*.jar
 * scholarchain.hadoop.HadoopPipelineMain ...`). Bounds and versions come from
 * `ConfigLoader.loadHadoop` over the process environment; every location comes from the arguments,
 * never from code. The EMR smoke-run script that supplies them belongs to infra-engineer.
 *
 * {{{
 *   --run-id <label or run-<32 hex>>   --output-root <uri>      [--input-root <uri>]
 *   --dblp-dtd <file>   --dblp <file>...   --openalex-works <file>...   --openalex-authors <file>...
 *   --crossref <file>...   --orcid <file>...   --snapshot <SOURCE>=<date>...
 * }}}
 *
 * `--run-id`: a label is turned into a run ID derived from the run manifest, including the build's
 * git commit (`HadoopPipeline.resolve`); a value that is already a valid `run-<32 hex>` ID is used
 * as given, unchanged. On both paths the full manifest is written to
 * `<run root>/_run-manifest.json` ([[RunManifestFile]]) before any job output.
 *
 * Run discovery for a caller that passed a label: before the first job, standard output carries the
 * lines of [[RunDiscovery]] (`RUN_ID=<id>` first), and the write-once label index entry
 * `<output-root>/_run-index/label=<escaped label>/run_id=<id>/dataset_snapshot=<tag>.json`
 * ([[RunIndex]]) is written.
 */
object HadoopPipelineMain:
  final case class Args(
      runLabel: Option[String] = None,
      outputRoot: Option[String] = None,
      inputRoot: Option[String] = None,
      dtd: Option[String] = None,
      dblp: Vector[String] = Vector.empty,
      openAlexWorks: Vector[String] = Vector.empty,
      openAlexAuthors: Vector[String] = Vector.empty,
      crossref: Vector[String] = Vector.empty,
      orcid: Vector[String] = Vector.empty,
      snapshots: Map[SourceType, String] = Map.empty
  )

  def parse(args: Seq[String]): Either[String, Args] =
    @annotation.tailrec
    def go(rest: List[String], a: Args): Either[String, Args] =
      rest match
        case Nil                            => Right(a)
        case "--run-id" :: v :: t           => go(t, a.copy(runLabel = Some(v)))
        case "--output-root" :: v :: t      => go(t, a.copy(outputRoot = Some(v)))
        case "--input-root" :: v :: t       => go(t, a.copy(inputRoot = Some(v)))
        case "--dblp-dtd" :: v :: t         => go(t, a.copy(dtd = Some(v)))
        case "--dblp" :: v :: t             => go(t, a.copy(dblp = a.dblp :+ v))
        case "--openalex-works" :: v :: t   => go(t, a.copy(openAlexWorks = a.openAlexWorks :+ v))
        case "--openalex-authors" :: v :: t =>
          go(t, a.copy(openAlexAuthors = a.openAlexAuthors :+ v))
        case "--crossref" :: v :: t => go(t, a.copy(crossref = a.crossref :+ v))
        case "--orcid" :: v :: t    => go(t, a.copy(orcid = a.orcid :+ v))
        case "--snapshot" :: v :: t =>
          v.split("=", 2) match
            case Array(s, d) if d.trim.nonEmpty =>
              SourceType.fromWire(s.trim.toUpperCase(java.util.Locale.ROOT)) match
                case Right(src) => go(t, a.copy(snapshots = a.snapshots + (src -> d.trim)))
                case Left(msg)  => Left(msg)
            case _ => Left(s"--snapshot expects <SOURCE>=<date>, was '$v'")
        case other :: _ => Left(s"unknown or incomplete argument '$other'")
    go(args.toList, Args())

  def main(args: Array[String]): Unit =
    System.exit(ToolRunner.run(new Configuration(), new PipelineTool, args))

  final class PipelineTool extends Configured with Tool:
    def run(args: Array[String]): Int =
      val parsed = parse(args.toIndexedSeq).flatMap { a =>
        for
          label  <- a.runLabel.toRight("--run-id is required")
          out    <- a.outputRoot.toRight("--output-root is required")
          dtd    <- a.dtd.toRight("--dblp-dtd is required")
          hadoop <- ConfigLoader
            .loadHadoop(sys.env)
            .left
            .map(_.map(e => s"${e.path}: ${e.message}").mkString("; "))
        yield (a, label, out, dtd, hadoop)
      }
      parsed match
        case Left(msg) =>
          System.err.println(s"scholarchain-hadoop: $msg")
          2
        case Right((a, label, out, dtd, hadoop)) =>
          val inputs = PipelineInputs(
            a.dblp.map(new Path(_)),
            new Path(dtd),
            a.openAlexWorks.map(new Path(_)),
            a.openAlexAuthors.map(new Path(_)),
            a.crossref.map(new Path(_)),
            a.orcid.map(new Path(_))
          )
          val recorded = inputs.all.map(_.toString)
          val run      = PipelineRun.resolve(
            label,
            recorded,
            a.snapshots,
            new Path(out),
            a.inputRoot,
            hadoop,
            RunIdentity.current()
          )
          RunDiscovery.lines(run).foreach(println)
          Console.out.flush()
          val report = HadoopPipeline.run(getConf, run, inputs)
          println(PipelineSummary.render(report))
          0

/** Human-readable run summary. */
object PipelineSummary:
  def render(r: PipelineReport): String =
    val sb                         = new StringBuilder
    def line(s: String = ""): Unit = sb.append(s).append('\n')
    line("=== ScholarChain Hadoop pipeline summary ===")
    line(s"run label         : ${r.run.runLabel}")
    line(s"run ID            : ${r.run.runId} (${r.run.resolution.source.wire})")
    line(s"dataset snapshot  : ${r.run.snapshotTag}")
    line(s"run root          : ${r.run.runRoot}")
    line(s"run manifest      : ${RunManifestFile.path(r.run)}")
    line(
      s"build             : git commit ${r.run.resolution.identity.build.gitCommit}, dirty ${r.run.resolution.identity.build.gitDirty}"
    )
    line(
      s"record policy     : ${r.run.resolution.identity.recordPolicyVersion(r.run.hadoop.policyVersion)}"
    )
    line()
    line("Job graph (execution order):")
    r.jobs.foreach { j =>
      line(
        f"  ${j.spec.order}%d. ${j.spec.name}%-24s map tasks (input splits) = ${j.mapTasks}%d, reducers (partitions) = ${j.reduceTasks}%d [hadoop.reducers.${j.spec.configKey}]"
      )
    }
    r.jobs.foreach { j =>
      line()
      line(s"--- ${j.spec.order}. ${j.spec.name} ---")
      line(s"  inputs:")
      j.inputs.foreach(i => line(s"    $i"))
      line(s"  output: ${j.output}")
      line(s"  output directories (records written):")
      j.outputDirs.foreach((d, n) => line(s"    ${j.output}/$d  ($n)"))
      val identity = Counters.Outcome.All.map(n => s"$n ${j.outcome(n)}").mkString(" + ")
      val holds    = if j.outcomeTotal == j.pipeline(Counters.Input) then "holds" else "VIOLATED"
      line(
        s"  outcomes: $identity = ${j.outcomeTotal}; INPUT_RECORDS = ${j.pipeline(Counters.Input)} ($holds)"
      )
      line(s"  counters:")
      j.counters.groupBy(_.group).toSeq.sortBy(_._1).foreach { (g, cs) =>
        line(s"    [$g]")
        cs.sortBy(_.name).foreach(c => line(s"      ${c.name} = ${c.value}"))
      }
      if j.stats.nonEmpty then
        line(s"  maxima (largest over ${j.stats.size} task-local values):")
        j.stats.groupBy(_.stat).toSeq.sortBy(_._1).foreach { (_, ss) =>
          val s = ss.reduce(StatRecord.better)
          line(s"    ${s.stat} = ${s.value} (${s.ref.replace('\t', ' ')})")
        }
    }
    line()
    line("Rejects by stage and reason code:")
    val rejects =
      r.jobs.flatMap(_.counters.filter(_.group == Counters.RejectReasons)).sortBy(_.name)
    if rejects.isEmpty then line("  none")
    else rejects.foreach(c => line(s"  ${c.name} = ${c.value}"))
    line()
    def stat(name: String, label: String): Unit =
      line(
        s"$label: " + r.stat(name).fold("none")(s => s"${s.value} (${s.ref.replace('\t', ' ')})")
      )
    stat(StatRecord.MaxTeamSize, "Maximum observed team size")
    stat(StatRecord.MaxPairExpansion, "Largest pair expansion (n(n-1)/2)")
    stat(StatRecord.MaxBlockBeforeSplit, "Largest blocking group before splitting")
    stat(StatRecord.MaxBlockAfterSplit, "Largest blocking group after splitting")
    line(s"Oversize team threshold (reporting only): ${r.run.hadoop.teams.oversizeTeamThreshold}")
    line(
      s"Max block size / oversize policy: ${r.run.hadoop.blocking.maxBlockSize} / ${r.run.hadoop.blocking.oversizePolicy.wire}"
    )
    sb.toString
