package scholarchain.hadoop

import java.nio.charset.StandardCharsets
import java.util.Properties
import scholarchain.core.PolicyVersion
import scholarchain.entityresolution.{
  ResearcherBlocking,
  ResearcherFeatures,
  WorkBlocking,
  WorkFeatures
}

/**
 * The code-owned versions a Hadoop run depends on (rulings-10 item 2).
 *
 * [[CodeVersion]] names this module's job graph and its record formats. It is a policy-version
 * token (`<family>-v<n>`) and is bumped whenever pipeline logic or an internal record format
 * changes. `v2`: streaming blocking (secondary sort) and compact pair observations, DBLP venue
 * types, and work-topic links.
 *
 * The record policy version written to every record's `provenance.policyVersion` is
 * `PolicyVersion.compose(hadoop.policy-version, components)`, where the components are the
 * entity-resolution key-set and feature-set versions and [[CodeVersion]], for example
 * `hadoop-v1+rbk-v2+rft-v2+scholarchain-hadoop-pipeline-v2+wbk-v2+wft-v2`. No component is a
 * literal here: each comes from the code that owns it.
 */
object PipelineVersions:
  val CodeVersion: String = "scholarchain-hadoop-pipeline-v2"

  /** Run-manifest parameter name to version, for every code-owned version the run depends on. */
  val Components: Map[String, String] = Map(
    "er.researcher-blocking.key-set-version"     -> ResearcherBlocking.KeySetVersion,
    "er.work-blocking.key-set-version"           -> WorkBlocking.KeySetVersion,
    "er.researcher-features.feature-set-version" -> ResearcherFeatures.FeatureSetVersion,
    "er.work-features.feature-set-version"       -> WorkFeatures.FeatureSetVersion
  )

  /** `PolicyVersion.compose(base, components + codeVersion)`; fails on a malformed token. */
  def recordPolicyVersion(
      base: String,
      components: Map[String, String] = Components,
      codeVersion: String = CodeVersion
  ): String =
    PolicyVersion
      .compose(base, components.values.toVector :+ codeVersion)
      .fold(
        msg => throw new IllegalStateException(s"cannot compose the record policy version: $msg"),
        identity
      )

/**
 * The build the job code came from: the git commit and dirty flag that build-engineer embeds
 * (`build.sbt`, "Build identity").
 *
 * Read from the classpath resource [[BuildIdentity.ResourceName]] (`git.commit`, `git.dirty`),
 * which is on the hadoop module's classpath and inside its assembly jar; when that resource is
 * absent, from the manifest attributes [[BuildIdentity.CommitAttribute]] and
 * [[BuildIdentity.DirtyAttribute]] of the jar that holds this class. A build with neither, or with
 * malformed values, fails: a run never silently loses its code identity.
 *
 * @param gitCommit
 *   40 lower-case hex digits, or `unknown` when the build could not read git
 * @param gitDirty
 *   true when the tree had uncommitted changes (always true for `unknown`)
 */
final case class BuildIdentity(gitCommit: String, gitDirty: Boolean)

object BuildIdentity:
  val ResourceName: String    = "scholarchain-build.properties"
  val CommitAttribute: String = "ScholarChain-Git-Commit"
  val DirtyAttribute: String  = "ScholarChain-Git-Dirty"

  private val Commit = "^([0-9a-f]{40}|unknown)$".r

  /** Validate raw values; `Left` explains what is wrong. */
  def of(commit: String, dirty: String): Either[String, BuildIdentity] =
    val c = Option(commit).map(_.trim).getOrElse("")
    val d = Option(dirty).map(_.trim).getOrElse("")
    if !Commit.matches(c) then Left(s"git commit '$c' is neither 40 lower-case hex nor 'unknown'")
    else if d != "true" && d != "false" then Left(s"git dirty flag '$d' is neither true nor false")
    else Right(BuildIdentity(c, d == "true"))

  private def fromResource(loader: ClassLoader): Option[Either[String, BuildIdentity]] =
    Option(loader.getResourceAsStream(ResourceName)).map { in =>
      try
        val p = new Properties()
        p.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8))
        of(p.getProperty("git.commit"), p.getProperty("git.dirty"))
      finally in.close()
    }

  private def fromManifest(): Option[Either[String, BuildIdentity]] =
    Option(classOf[BuildIdentity].getProtectionDomain.getCodeSource)
      .flatMap(cs => Option(cs.getLocation))
      .map(u => new java.io.File(u.toURI))
      .filter(f => f.isFile && f.getName.endsWith(".jar"))
      .flatMap { f =>
        val jar = new java.util.jar.JarFile(f)
        try
          Option(jar.getManifest).map(_.getMainAttributes).flatMap { a =>
            Option(a.getValue(CommitAttribute)).map(c => of(c, a.getValue(DirtyAttribute)))
          }
        finally jar.close()
      }

  /** The identity of the running build; throws when none can be read. */
  def current(loader: ClassLoader = classOf[BuildIdentity].getClassLoader): BuildIdentity =
    fromResource(loader).orElse(fromManifest()) match
      case Some(Right(b))  => b
      case Some(Left(msg)) => throw new IllegalStateException(s"malformed build identity: $msg")
      case None            =>
        throw new IllegalStateException(
          s"no build identity: neither the classpath resource $ResourceName nor the jar manifest " +
            s"attribute $CommitAttribute was found; build the job with sbt (build-engineer)"
        )

/**
 * Everything code- and build-owned that the run ID covers, besides inputs, snapshots, and
 * configuration: the job-graph code version, the build's git identity, and the entity-resolution
 * versions ([[PipelineVersions.Components]]).
 */
final case class RunIdentity(
    codeVersion: String,
    build: BuildIdentity,
    components: Map[String, String]
):
  /** The record policy version of a run with this identity and pipeline base token. */
  def recordPolicyVersion(base: String): String =
    PipelineVersions.recordPolicyVersion(base, components, codeVersion)

object RunIdentity:
  /** The identity of the code that is running now. */
  def current(): RunIdentity =
    RunIdentity(PipelineVersions.CodeVersion, BuildIdentity.current(), PipelineVersions.Components)
