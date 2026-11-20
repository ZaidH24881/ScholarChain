package scholarchain.storage

import scholarchain.core.*
import scholarchain.storage.aws.{AwsErrors, DynamoDbValues}
import scholarchain.storage.fake.InMemoryKeyValueStore
import software.amazon.awssdk.awscore.exception.AwsErrorDetails
import software.amazon.awssdk.services.dynamodb.model.DynamoDbException
import software.amazon.awssdk.services.s3.model.S3Exception
import Fixtures.*

class ItemsSuite extends munit.FunSuite:

  private def roundTrip[A <: Product](kind: RecordKind, a: A, pk: String, sk: Option[String])(using
      upickle.default.ReadWriter[A]
  ): Item =
    val codec  = AnalyticsCodecs.forFamily(kind.family).get.asInstanceOf[AnalyticsCodec[A]]
    val spec   = DynamoDbLoadSpec("t", pk, sk)
    val schema = right(codec.keySchema(spec))
    val p      = codec.prepare(
      Json.encode(a),
      spec,
      schema,
      "lm:" + "0" * 32,
      RunB,
      Some(Window),
      ServiceLimits.DynamoDbMaxItemBytes
    )
    val prepared = p.fold(e => fail(s"rejected: $e"), identity)
    assertEquals(codec.decodeItem(prepared.item), Right(a))
    // the run stamp is the loading run, a top-level string; recordRunId stays the record's own run
    assertEquals(prepared.item(ItemAttributes.LoadRunId), AttrValue.S(RunB))
    assertEquals(prepared.item("windowKey"), AttrValue.S("2015-2026"))
    assertEquals(prepared.item("windowStartYear"), AttrValue.N("2015"))
    assertEquals(prepared.item("windowEndYear"), AttrValue.N("2026"))
    assertEquals(prepared.item(ItemAttributes.RecordRunId), AttrValue.S(RunA))
    assertEquals(prepared.key.keySet, schema.keyNames.toSet)
    prepared.item

  test("every DynamoDB analytics item type round-trips to the exact core record") {
    val edge = roundTrip(RecordKind.CoauthorEdge, EdgeRec, "edgeId", None)
    assertEquals(edge("jointPublicationCount"), AttrValue.N("2"))
    assertEquals(edge("weight"), AttrValue.N("1.5"))
    assert(
      !edge.contains("window") && !edge.contains("collaborationSpan") && !edge.contains(
        "provenance"
      )
    )
    val metrics =
      roundTrip(RecordKind.ResearcherMetrics, MetricsRec, "researcherId", Some("windowKey"))
    assertEquals(metrics("coreness"), AttrValue.N("1"))
    assert(!metrics.contains("bridge"))
    roundTrip(RecordKind.Component, component(R1, 2), "componentId", Some("windowKey"))
    val community = roundTrip(RecordKind.Community, CommunityRec, "communityId", Some("windowKey"))
    assertEquals(community("converged"), AttrValue.Bool(true))
    assert(!community.contains("algorithmParameters"))
    roundTrip(RecordKind.CommunityMembership, membership(R2), "researcherId", Some("windowKey"))
    roundTrip(RecordKind.ResearcherBridge, BridgeRec, "researcherId", Some("windowKey"))
    roundTrip(RecordKind.PathResult, PathRec, "pathResultId", None)
    val hop = roundTrip(RecordKind.PathHop, HopRec, "pathResultId", Some("hopIndex"))
    assertEquals(hop("hopIndex"), AttrValue.N("1"))
  }

  test("absent optional attributes are left out, not stored as NULL") {
    val m    = MetricsRec.copy(communityId = None, coreness = None)
    val item = roundTrip(RecordKind.ResearcherMetrics, m, "researcherId", Some("windowKey"))
    assert(!item.contains("communityId") && !item.contains("coreness"))
  }

  test("no loadable attribute collides with a reserved item attribute") {
    AnalyticsCodecs.all.foreach(c =>
      assert(
        LoadableAttributes.forKind(c.kind).forall(a => !ItemAttributes.Reserved.contains(a.name))
      )
    )
  }

  test("a stored item whose recordHash does not match its JSON is refused on read") {
    val item = roundTrip(RecordKind.Component, component(R1, 2), "componentId", Some("windowKey"))
    val bad  = item + (ItemAttributes.RecordHash -> AttrValue.S(StableHash.contentHash("x")))
    assert(ItemAttributes.record[ComponentRecord](bad).isLeft)
  }

  test("numbers: doubles map to DynamoDB numbers; NaN and infinities are refused") {
    assertEquals(AttrValue.decimal(0.1), Right(AttrValue.N("0.1")))
    assertEquals(AttrValue.decimal(-0.0), Right(AttrValue.N("0")))
    assertEquals(AttrValue.decimal(1e20), Right(AttrValue.N("1E+20")))
    assert(AttrValue.decimal(Double.NaN).isLeft)
    assert(AttrValue.decimal(Double.PositiveInfinity).isLeft)
  }

  test("item size counts attribute names and UTF-8 bytes") {
    assertEquals(ItemSize.of(Map("ab" -> AttrValue.S("é"))), 4L)
    assertEquals(ItemSize.of(Map("n" -> AttrValue.N("12"))), 4L)
  }

  test("conditions render with placeholders only") {
    val c = Condition.Or(
      Condition.NotExists("lookupKey"),
      Condition.LessThan("expiresAt", AttrValue.N("5"))
    )
    val r = Condition.render(c)
    assertEquals(r.expression, "(attribute_not_exists(#n0)) OR (#n1 < :v0)")
    assertEquals(r.names, Map("#n0" -> "lookupKey", "#n1" -> "expiresAt"))
    assertEquals(r.values, Map(":v0" -> AttrValue.N("5")))
  }

  test("SDK attribute values round-trip") {
    val item: Item = Map(
      "s" -> AttrValue.S("x"),
      "n" -> AttrValue.N("1.5"),
      "b" -> AttrValue.Bool(true),
      "z" -> AttrValue.Null,
      "l" -> AttrValue.L(Vector(AttrValue.S("a"))),
      "m" -> AttrValue.M(Map("k" -> AttrValue.N("2")))
    )
    assertEquals(DynamoDbValues.itemFromSdk(DynamoDbValues.itemToSdk(item)), Right(item))
  }

  test("SDK exceptions map to the classified storage errors (no network)") {
    def dyn(status: Int, code: String) =
      DynamoDbException
        .builder()
        .statusCode(status)
        .awsErrorDetails(AwsErrorDetails.builder().errorCode(code).build())
        .build()
    assert(AwsErrors.dynamoDb(dyn(400, "ProvisionedThroughputExceededException"), "t").retryable)
    assert(
      AwsErrors
        .dynamoDb(dyn(400, "ConditionalCheckFailedException"), "t")
        .isInstanceOf[StorageError.ConditionFailed]
    )
    val pre = S3Exception
      .builder()
      .statusCode(412)
      .awsErrorDetails(AwsErrorDetails.builder().errorCode("PreconditionFailed").build())
      .build()
    assertEquals(
      AwsErrors.s3(pre, "b", "k", isPut = true),
      StorageError.PreconditionFailed("b", "k")
    )
    val timeout = software.amazon.awssdk.core.exception.SdkClientException
      .create("x", new java.net.SocketTimeoutException("t"))
    assert(AwsErrors.s3(timeout, "b", "k", isPut = true).isInstanceOf[StorageError.Timeout])
  }

  test("Neptune: only a failure to connect is retryable; once sent, a client failure is final") {
    import software.amazon.awssdk.core.exception.{
      ApiCallAttemptTimeoutException,
      ApiCallTimeoutException,
      SdkClientException
    }
    def client(cause: Throwable) = SdkClientException.create("x", cause)
    // the request may have reached Neptune: one query-timeout bound, no retry (B03-9)
    val finals = Vector(
      ApiCallTimeoutException.create(30000L),
      ApiCallAttemptTimeoutException.create(30000L),
      client(new java.io.IOException("Connection reset")),
      client(new java.net.SocketTimeoutException("Read timed out")),
      client(new java.net.SocketException("Connection reset"))
    )
    finals.foreach { e =>
      val got = AwsErrors.neptune(e)
      assert(!got.retryable, s"$e was classified as retryable $got")
      assert(got.isInstanceOf[StorageError.Unexpected], got)
    }
    // the request provably never reached Neptune: retryable
    val neverSent = Vector(
      client(new java.net.ConnectException("Connection refused")),
      client(new java.net.UnknownHostException("neptune.invalid")),
      client(new java.net.NoRouteToHostException("no route"))
    )
    neverSent.foreach(e => assert(AwsErrors.neptune(e).retryable, e))
  }

  // ---- The fake's DynamoDB semantics ---------------------------------------------------------

  private val schema = KeySchema("pk", KeyType.S, Some("sk" -> KeyType.N))
  private def fresh  = InMemoryKeyValueStore(Map("t" -> schema), queryPageBytes = 1000)
  private def item(sk: Int, pad: Int = 0): Item =
    Map(
      "pk"  -> AttrValue.S("p"),
      "sk"  -> AttrValue.integer(sk.toLong),
      "pad" -> AttrValue.S("x" * pad)
    )

  test("fake: batch writes of more than 25 items or duplicate keys are refused") {
    val s = fresh
    assert(
      s.batchWrite("t", (1 to 26).map(item(_)).toVector)
        .left
        .exists(_.isInstanceOf[StorageError.ValidationFailed])
    )
    assert(s.batchWrite("t", Vector(item(1), item(1))).isLeft)
    assertEquals(s.batchWrite("t", (1 to 25).map(item(_)).toVector), Right(Vector.empty))
  }

  test("fake: unprocessed items are returned, not written") {
    val s = fresh
    s.leaveUnprocessed(2)
    assertEquals(s.batchWrite("t", (1 to 5).map(item(_)).toVector).map(_.size), Right(2))
    assertEquals(s.items("t").size, 3)
  }

  test("fake: the 400 KB item limit, empty and mistyped keys") {
    val s = fresh
    assert(s.put("t", item(1, 410 * 1024), None).isLeft)
    assert(s.put("t", Map("pk" -> AttrValue.S(""), "sk" -> AttrValue.N("1")), None).isLeft)
    assert(s.put("t", Map("pk" -> AttrValue.S("p"), "sk" -> AttrValue.S("1")), None).isLeft)
  }

  test("fake: conditions hold or fail") {
    val s = fresh
    assert(s.put("t", item(1), Some(Condition.NotExists("pk"))).isRight)
    assert(
      s.put("t", item(1), Some(Condition.NotExists("pk")))
        .left
        .exists(_.isInstanceOf[StorageError.ConditionFailed])
    )
  }

  test("fake: query pages by size and limit with LastEvaluatedKey, in sort key order") {
    val s = fresh
    (1 to 5).reverse.foreach(i => s.put("t", item(i, 300), None))
    val p1 = s.query("t", "pk" -> AttrValue.S("p"), None, 10, consistent = true).toOption.get
    assertEquals(
      p1.items.map(_("sk")),
      Vector(AttrValue.N("1"), AttrValue.N("2"), AttrValue.N("3"))
    )
    val p2 = s
      .query("t", "pk" -> AttrValue.S("p"), p1.lastEvaluatedKey, 10, consistent = true)
      .toOption
      .get
    assertEquals(p2.items.map(_("sk")), Vector(AttrValue.N("4"), AttrValue.N("5")))
    assertEquals(p2.lastEvaluatedKey, None)
    val l = s.query("t", "pk" -> AttrValue.S("p"), None, 1, consistent = true).toOption.get
    assertEquals(l.items.size, 1); assert(l.lastEvaluatedKey.nonEmpty)
  }
