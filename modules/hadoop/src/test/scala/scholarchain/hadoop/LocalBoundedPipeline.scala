package scholarchain.hadoop

import java.nio.file.{Files, Path as JPath}
import scala.jdk.CollectionConverters.*
import scholarchain.core.config.ConfigLoader

/**
 * Local bounded pipeline: the whole job graph through LocalJobRunner over the committed samples.
 *
 * {{{
 *   sbt "hadoop/Test/runMain scholarchain.hadoop.LocalBoundedPipeline --run-id local-p4-001"
 * }}}
 *
 * Reads only files below `datasets/samples/`. Writes only below the repository-root build-scratch
 * directory `target/local-pipeline/`: records under `run_id=<run ID>/dataset_snapshot=<tag>/` and
 * Hadoop scratch under `_scratch/<run ID>/`, plus the run's label index entry under `_run-index/`
 * (`RunIndex`). The run ID is derived from the label (see `HadoopPipeline.resolve`). Idempotent for
 * one run ID: this local entry point first deletes that run's own directories (run root, index
 * entry, scratch) below `target/local-pipeline/`, then recomputes them, so a repeat gives the same
 * records at the same paths. (The cluster entry point never deletes; it refuses an existing
 * output.) Configuration comes from `ConfigLoader.loadHadoop` over the process environment.
 */
object LocalBoundedPipeline:

  private def deleteTree(p: JPath, within: JPath): Unit =
    val target = p.toAbsolutePath.normalize()
    if !target.startsWith(within) || target == within then
      throw new IllegalStateException(s"refusing to delete $target: not below $within")
    if Files.exists(target) then
      val s = Files.walk(target)
      try s.iterator().asScala.toVector.sortBy(-_.getNameCount).foreach(Files.delete)
      finally s.close()

  def main(args: Array[String]): Unit =
    val label = args.toList match
      case "--run-id" :: v :: Nil if v.trim.nonEmpty => v.trim
      case _                                         =>
        System.err.println("usage: LocalBoundedPipeline --run-id <label>")
        sys.exit(2)
    val hadoop = ConfigLoader.loadHadoop(sys.env) match
      case Right(h)   => h
      case Left(errs) =>
        System.err.println(
          errs
            .map(e => s"${e.path}: ${e.message}")
            .mkString("configuration errors:\n  ", "\n  ", "")
        )
        sys.exit(2)
    val root      = LocalRepo.root()
    val outRoot   = root.resolve("target/local-pipeline").toAbsolutePath.normalize()
    val inputs    = LocalRepo.sampleInputs(root)
    val snapshots = LocalRepo.manifestSnapshots(root)
    val rootStr   = root.toAbsolutePath.normalize().toString
    val recorded  = inputs.all.map(p => p.toUri.getPath.stripPrefix(rootStr + "/"))
    val run       = PipelineRun.resolve(
      label,
      recorded,
      snapshots,
      LocalRepo.hpath(outRoot),
      Some(rootStr),
      hadoop,
      RunIdentity.current()
    )
    val runId   = run.runId
    val runDir  = outRoot.resolve(s"run_id=$runId")
    val scratch = outRoot.resolve("_scratch").resolve(runId)
    val index   = outRoot
      .resolve(RunIndex.DirName)
      .resolve(s"label=${RunIndex.escapeLabel(label)}")
      .resolve(s"run_id=$runId")
    deleteTree(runDir, outRoot)
    deleteTree(index, outRoot)
    deleteTree(scratch, outRoot)
    RunDiscovery.lines(run).foreach(println)
    Files.createDirectories(scratch)
    val report = HadoopPipeline.run(LocalRepo.localConf(scratch), run, inputs)
    deleteTree(scratch, outRoot)
    println(PipelineSummary.render(report))
