package scholarchain.storage

import software.amazon.awssdk.auth.credentials.{AwsCredentialsProvider, DefaultCredentialsProvider}

/**
 * How the bounded `AwsLive` suites reach AWS (Phase 11, human ruling 9b, B05-7). The approved path
 * is `aws login --profile scholarchain` in the home region `us-east-2`, with the application
 * getting the session's temporary credentials from exported environment variables (`aws configure
 * export-credentials`). The suites therefore use the SDK default credentials chain, which reads the
 * exported variables first and only then the named profile; never a static-key or profile-only
 * provider. No IAM user and no long-term key is assumed.
 *
 * A suite runs only when `SCHOLARCHAIN_AWS_LIVE_ENV` is the approved environment `dev`. The profile
 * (`SCHOLARCHAIN_AWS_LIVE_PROFILE`) defaults to `scholarchain` and the region
 * (`SCHOLARCHAIN_AWS_REGION`) to `us-east-2`; any other value is refused, so a live test can never
 * run under another profile or in a region the account denies. Nothing here resolves credentials:
 * [[credentials]] builds the lazy default chain, and only a live test (never `sbt check`) calls it.
 */
object LiveAws:
  val ApprovedEnv: String     = "dev"
  val ApprovedProfile: String = "scholarchain"
  val ApprovedRegion: String  = "us-east-2"

  /** The profile and region a live suite uses. */
  final case class Plan(profile: String, region: String)

  /** The plan for `env`, or why a live suite must not run. */
  def plan(env: Map[String, String]): Either[String, Plan] =
    def get(n: String): Option[String] = env.get(n).map(_.trim).filter(_.nonEmpty)
    val profile = get("SCHOLARCHAIN_AWS_LIVE_PROFILE").getOrElse(ApprovedProfile)
    val region  = get("SCHOLARCHAIN_AWS_REGION").getOrElse(ApprovedRegion)
    for
      _ <- Either.cond(
        get("SCHOLARCHAIN_AWS_LIVE_ENV").contains(ApprovedEnv),
        (),
        s"SCHOLARCHAIN_AWS_LIVE_ENV must be $ApprovedEnv"
      )
      _ <- Either.cond(
        profile == ApprovedProfile,
        (),
        s"the live profile must be $ApprovedProfile (aws login), was $profile"
      )
      _ <- Either.cond(
        region == ApprovedRegion,
        (),
        s"the live region must be the home region $ApprovedRegion, was $region"
      )
    yield Plan(profile, region)

  /**
   * The SDK default credentials chain with the plan's profile: exported `AWS_ACCESS_KEY_ID`,
   * `AWS_SECRET_ACCESS_KEY`, and `AWS_SESSION_TOKEN` first (the `aws login` path), then the
   * profile. Lazy: nothing is read until a client signs its first request.
   */
  def credentials(p: Plan): AwsCredentialsProvider =
    DefaultCredentialsProvider.builder().profileName(p.profile).build()
