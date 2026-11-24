package scholarchain.storage.aws

import scala.util.control.NonFatal
import scholarchain.core.config.ConfigLoader
import scholarchain.storage.*

/**
 * `load-stores` and `verify-stores` over the AWS adapters (Phase 15). Services calls [[run]] when
 * [[StoreCommand.isCommand]] holds and exits with the returned status; nothing here exits the
 * process. Settings come from `ConfigLoader.loadRuntime(env)` and [[StoreLoadLimits]]; credentials
 * from the task role (the default chain). No embedding provider, no LLM, and no HTTP server is
 * constructed.
 */
object StoreCommandRunner:
  def run(args: Seq[String], env: Map[String, String], out: String => Unit): Int =
    StoreCommand.parse(args) match
      case Left(msg) =>
        out(s"${msg}. ${StoreCommand.Usage}")
        StoreExit.Usage
      case Right(command) =>
        settings(env) match
          case Left(errs) =>
            errs.foreach(e => out(s"CONFIG_ERROR ${e.replaceAll("\\s+", " ")}"))
            StoreExit.Refused
          case Right(s) =>
            try execute(command, s, out)
            catch
              case NonFatal(e) =>
                out(s"STORE_COMMAND_FAILED ${e.getClass.getSimpleName}")
                StoreExit.Failure

  def settings(env: Map[String, String]): Either[Vector[String], StoreCommandSettings] =
    for
      c <- ConfigLoader.loadRuntime(env).left.map(_.map(e => s"${e.path}: ${e.message}"))
      l <- StoreLoadLimits.load(env)
      s <- StoreSettings.storage(c)
      v <- StoreSettings.vectors(c)
    yield StoreCommandSettings(
      s,
      StoreSettings.neptune(c),
      v,
      l,
      c.core.neptune.endpoint,
      c.core.neptune.port,
      c.core.retrieval.graphLimit,
      c.core.retrieval.maxPathDepth
    )

  private def execute(
      command: StoreCommand,
      settings: StoreCommandSettings,
      out: String => Unit
  ): Int =
    val credentials = AwsClients.defaultCredentials()
    val aws         = settings.storage.aws
    val s3          = AwsClients.s3(aws, credentials)
    val dynamo      = AwsClients.dynamoDb(aws, credentials)
    val vectors     = AwsClients.s3Vectors(aws, credentials)
    try
      val clock   = Clock.system
      val sleeper = Sleeper.thread
      val random  = java.util.Random()
      command match
        case c: StoreCommand.Load =>
          val neptune = neptuneClient(settings, aws, credentials)
          try
            val vs = S3VectorsStore(vectors)
            LoadStores(
              settings,
              LoadPorts(
                S3ObjectStore(s3),
                DynamoDbKeyValueStore(dynamo),
                vs,
                vs,
                NeptuneBulkLoadAdapter(neptune)
              ),
              clock,
              sleeper,
              random,
              out
            ).run(c)
          finally neptune.close()
        case c: StoreCommand.Verify =>
          // full-scan counts need a longer bound than a request-path query
          val bound = settings.limits.verifyQueryTimeoutMillis
          val slow  = aws.copy(
            apiCallTimeoutMillis = bound.toLong,
            apiCallAttemptTimeoutMillis = bound.toLong,
            socketTimeoutMillis = bound.toLong
          )
          val neptune = neptuneClient(settings, slow, credentials)
          try
            VerifyStores(
              settings,
              VerifyPorts(
                S3ObjectStore(s3),
                DynamoDbKeyValueStore(dynamo),
                S3VectorsStore(vectors),
                NeptuneOpenCypherPort(neptune, bound)
              ),
              clock,
              sleeper,
              random,
              out
            ).run(c)
          finally neptune.close()
    finally
      s3.close()
      dynamo.close()
      vectors.close()

  private def neptuneClient(
      settings: StoreCommandSettings,
      aws: AwsClientSettings,
      credentials: software.amazon.awssdk.auth.credentials.AwsCredentialsProvider
  ) = AwsClients.neptuneData(
    aws,
    settings.neptuneEndpoint,
    settings.neptunePort,
    credentials
  )
