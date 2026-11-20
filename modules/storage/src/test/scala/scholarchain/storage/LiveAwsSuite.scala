package scholarchain.storage

/**
 * The credential and region plan of the `AwsLive` suites (Phase 11, ruling 9b, B05-7). Runs in
 * every test run: it builds no client and resolves no credentials.
 */
class LiveAwsSuite extends munit.FunSuite:
  private val dev = Map("SCHOLARCHAIN_AWS_LIVE_ENV" -> "dev")

  test("the approved path: env dev, profile scholarchain, home region us-east-2 by default") {
    assertEquals(LiveAws.plan(dev), Right(LiveAws.Plan("scholarchain", "us-east-2")))
    assertEquals(
      LiveAws.plan(
        dev ++ Map(
          "SCHOLARCHAIN_AWS_LIVE_PROFILE" -> " scholarchain ",
          "SCHOLARCHAIN_AWS_REGION"       -> "us-east-2"
        )
      ),
      Right(LiveAws.Plan("scholarchain", "us-east-2"))
    )
  }

  test("a live suite never runs outside dev, under another profile, or in another region") {
    assert(LiveAws.plan(Map.empty).left.exists(_.contains("must be dev")))
    assert(LiveAws.plan(Map("SCHOLARCHAIN_AWS_LIVE_ENV" -> "prod")).isLeft)
    assert(
      LiveAws
        .plan(dev + ("SCHOLARCHAIN_AWS_LIVE_PROFILE" -> "default"))
        .left
        .exists(_.contains("must be scholarchain"))
    )
    assert(
      LiveAws
        .plan(dev + ("SCHOLARCHAIN_AWS_REGION" -> "us-east-1"))
        .left
        .exists(_.contains("us-east-2"))
    )
  }

  test("credentials come from the SDK default chain (exported aws login variables first)") {
    // building the chain is lazy: nothing is read until a client signs a request, and none does
    val p = LiveAws.credentials(LiveAws.Plan("scholarchain", "us-east-2"))
    try
      assert(
        p.isInstanceOf[software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider],
        p.getClass.getName
      )
      assert(!p.isInstanceOf[software.amazon.awssdk.auth.credentials.ProfileCredentialsProvider])
    finally
      p match
        case c: AutoCloseable => c.close()
        case _                => ()
  }
