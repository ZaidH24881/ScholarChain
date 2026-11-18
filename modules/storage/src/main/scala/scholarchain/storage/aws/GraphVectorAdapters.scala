package scholarchain.storage.aws

import java.time.Duration
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal
import scholarchain.storage.*
import software.amazon.awssdk.awscore.AwsRequestOverrideConfiguration
import software.amazon.awssdk.core.SdkNumber
import software.amazon.awssdk.core.document.Document
import software.amazon.awssdk.services.neptunedata.NeptunedataClient
import software.amazon.awssdk.services.neptunedata.model as np
import software.amazon.awssdk.services.s3vectors.S3VectorsClient
import software.amazon.awssdk.services.s3vectors.model as sv

/** Conversion between SDK `Document`s and ujson / [[MetaValue]]. */
object Documents:
  def toUjson(d: Document): ujson.Value =
    if d == null || d.isNull then ujson.Null
    else if d.isString then ujson.Str(d.asString())
    else if d.isBoolean then ujson.Bool(d.asBoolean())
    else if d.isNumber then ujson.Num(d.asNumber().doubleValue())
    else if d.isList then ujson.Arr.from(d.asList().asScala.map(toUjson))
    else ujson.Obj.from(d.asMap().asScala.toSeq.map((k, v) => k -> toUjson(v)))

  def fromUjson(v: ujson.Value): Document = v match
    case ujson.Null    => Document.fromNull()
    case ujson.Str(s)  => Document.fromString(s)
    case ujson.Bool(b) => Document.fromBoolean(b)
    case ujson.Num(n)  =>
      if n.isWhole && math.abs(n) < 9.0e15 then Document.fromNumber(SdkNumber.fromLong(n.toLong))
      else Document.fromNumber(SdkNumber.fromDouble(n))
    case ujson.Arr(xs) => Document.fromList(xs.map(fromUjson).asJava)
    case ujson.Obj(m)  => Document.fromMap(m.toSeq.map((k, x) => k -> fromUjson(x)).toMap.asJava)

  def metadata(m: Map[String, MetaValue]): Document =
    Document.fromMap(m.map((k, v) => k -> fromUjson(MetaValue.toJson(v))).asJava)

  def metadataOf(d: Document): Either[String, Map[String, MetaValue]] =
    toUjson(d) match
      case ujson.Obj(m) =>
        m.toSeq.foldLeft[Either[String, Map[String, MetaValue]]](Right(Map.empty))((acc, kv) =>
          acc.flatMap(a => MetaValue.fromJson(kv._2).map(x => a + (kv._1 -> x)))
        )
      case other => Left(s"metadata is not an object: $other")

/**
 * [[VectorReader]], [[VectorWriter]], and [[VectorCleanup]] over the S3 Vectors sync client. Never
 * calls `CreateIndex`, `DeleteIndex`, or any bucket operation: Terraform owns those resources.
 * Single attempt per call; never throws.
 */
final class S3VectorsStore(client: S3VectorsClient)
    extends VectorReader
    with VectorWriter
    with VectorCleanup:
  private def attempt[A](f: => Either[StorageError, A]): Either[StorageError, A] =
    try f
    catch case NonFatal(e) => Left(AwsErrors.s3Vectors(e))

  private def floats(d: sv.VectorData): Option[Vector[Float]] =
    Option(d).filter(_.hasFloat32).map(_.float32().asScala.map(_.floatValue).toVector)

  def getIndex(bucket: String, index: String): Either[StorageError, Option[IndexDescription]] =
    attempt {
      val ix = client
        .getIndex(sv.GetIndexRequest.builder().vectorBucketName(bucket).indexName(index).build())
        .index()
      val nf = Option(ix.metadataConfiguration())
        .filter(_.hasNonFilterableMetadataKeys)
        .map(_.nonFilterableMetadataKeys().asScala.toVector)
        .getOrElse(Vector.empty)
      Right(
        Some(
          IndexDescription(
            ix.indexName(),
            ix.dataTypeAsString(),
            ix.dimension().intValue,
            ix.distanceMetricAsString(),
            nf
          )
        )
      )
    } match
      case Left(StorageError.NotFound(_, _, _)) => Right(None)
      case other                                => other

  def getVectors(
      bucket: String,
      index: String,
      keys: Vector[String],
      returnData: Boolean,
      returnMetadata: Boolean
  ): Either[StorageError, Vector[StoredVector]] =
    attempt {
      val resp = client.getVectors(
        sv.GetVectorsRequest
          .builder()
          .vectorBucketName(bucket)
          .indexName(index)
          .keys(keys.asJava)
          .returnData(java.lang.Boolean.valueOf(returnData))
          .returnMetadata(java.lang.Boolean.valueOf(returnMetadata))
          .build()
      )
      val out = if resp.hasVectors then resp.vectors().asScala.toVector else Vector.empty
      out.foldLeft[Either[StorageError, Vector[StoredVector]]](Right(Vector.empty)) { (acc, v) =>
        acc.flatMap { a =>
          val md =
            if returnMetadata && v.metadata() != null then
              Documents.metadataOf(v.metadata()).map(Some(_)).left.map(StorageError.Invalid(_))
            else Right(None)
          md.map(m => a :+ StoredVector(v.key(), if returnData then floats(v.data()) else None, m))
        }
      }
    }

  def queryVectors(
      bucket: String,
      index: String,
      vector: Vector[Float],
      topK: Int,
      filter: Option[ujson.Value],
      returnMetadata: Boolean
  ): Either[StorageError, Vector[VectorMatch]] =
    attempt {
      val b = sv.QueryVectorsRequest
        .builder()
        .vectorBucketName(bucket)
        .indexName(index)
        .topK(Integer.valueOf(topK))
        .queryVector(sv.VectorData.fromFloat32(vector.map(java.lang.Float.valueOf).asJava))
        .returnMetadata(java.lang.Boolean.valueOf(returnMetadata))
        .returnDistance(java.lang.Boolean.TRUE)
      filter.foreach(f => b.filter(Documents.fromUjson(f)))
      val resp = client.queryVectors(b.build())
      val out  = if resp.hasVectors then resp.vectors().asScala.toVector else Vector.empty
      out.foldLeft[Either[StorageError, Vector[VectorMatch]]](Right(Vector.empty)) { (acc, v) =>
        acc.flatMap { a =>
          val md =
            if returnMetadata && v.metadata() != null then
              Documents.metadataOf(v.metadata()).map(Some(_)).left.map(StorageError.Invalid(_))
            else Right(None)
          md.map(m => a :+ VectorMatch(v.key(), Option(v.distance()).map(_.doubleValue), m))
        }
      }
    }

  def putVectors(
      bucket: String,
      index: String,
      vectors: Vector[PutVector]
  ): Either[StorageError, Unit] =
    attempt {
      val vs = vectors.map(v =>
        sv.PutInputVector
          .builder()
          .key(v.key)
          .data(sv.VectorData.fromFloat32(v.data.map(java.lang.Float.valueOf).asJava))
          .metadata(Documents.metadata(v.metadata))
          .build()
      )
      client.putVectors(
        sv.PutVectorsRequest
          .builder()
          .vectorBucketName(bucket)
          .indexName(index)
          .vectors(vs.asJava)
          .build()
      )
      Right(())
    }

  def deleteVectors(
      bucket: String,
      index: String,
      keys: Vector[String]
  ): Either[StorageError, Unit] =
    attempt {
      client.deleteVectors(
        sv.DeleteVectorsRequest
          .builder()
          .vectorBucketName(bucket)
          .indexName(index)
          .keys(keys.asJava)
          .build()
      )
      Right(())
    }

/**
 * [[OpenCypherPort]] over `executeOpenCypherQuery` with `parameters` (N5). The configured query
 * timeout is the request's API call timeout. A response without a `results` list, or one that fails
 * while it is read (N4), is a failure, never a partial result.
 */
final class NeptuneOpenCypherPort(client: NeptunedataClient, queryTimeoutMillis: Int)
    extends OpenCypherPort:
  def execute(query: CypherQuery): Either[StorageError, Vector[ujson.Obj]] =
    try
      val resp = client.executeOpenCypherQuery(
        np.ExecuteOpenCypherQueryRequest
          .builder()
          .openCypherQuery(query.text)
          .parameters(query.parametersJson)
          .overrideConfiguration(
            AwsRequestOverrideConfiguration
              .builder()
              .apiCallTimeout(Duration.ofMillis(queryTimeoutMillis.toLong))
              .build()
          )
          .build()
      )
      Documents.toUjson(resp.results()) match
        case ujson.Arr(rows) if rows.forall(_.objOpt.nonEmpty) =>
          Right(rows.map(_.asInstanceOf[ujson.Obj]).toVector)
        case other =>
          Left(
            StorageError.Unexpected(
              Service.Neptune,
              200,
              "NoResults",
              s"response holds no result rows: $other"
            )
          )
    catch case NonFatal(e) => Left(AwsErrors.neptune(e))

/**
 * [[NeptuneBulkLoadPort]] over `startLoaderJob` and `getLoaderJobStatus` (N2, N3). Used only with
 * the loader role's credentials.
 */
final class NeptuneBulkLoadAdapter(client: NeptunedataClient) extends NeptuneBulkLoadPort:
  def startLoad(r: NeptuneLoadRequest): Either[StorageError, String] =
    try
      val b = np.StartLoaderJobRequest
        .builder()
        .source(r.source)
        .format(np.Format.OPENCYPHER)
        .iamRoleArn(r.iamRoleArn)
        .s3BucketRegion(r.region)
        .mode(r.mode)
        .failOnError(java.lang.Boolean.valueOf(r.failOnError))
        .parallelism(r.parallelism.wire)
        .updateSingleCardinalityProperties(
          java.lang.Boolean.valueOf(r.updateSingleCardinalityProperties)
        )
        .queueRequest(java.lang.Boolean.valueOf(r.queueRequest))
        .userProvidedEdgeIds(java.lang.Boolean.valueOf(r.userProvidedEdgeIds))
      if r.dependencies.nonEmpty then b.dependencies(r.dependencies.asJava)
      val resp = client.startLoaderJob(b.build())
      Option(resp.payload())
        .flatMap(p => Option(p.get("loadId")))
        .toRight(
          StorageError.Unexpected(Service.Neptune, 200, "NoLoadId", "the loader returned no loadId")
        )
    catch case NonFatal(e) => Left(AwsErrors.neptune(e))

  def loadStatus(loadId: String): Either[StorageError, LoaderJobState] =
    try
      val resp =
        client.getLoaderJobStatus(np.GetLoaderJobStatusRequest.builder().loadId(loadId).build())
      val overall =
        Documents.toUjson(resp.payload()).objOpt.flatMap(_.get("overallStatus")).flatMap(_.objOpt)
      overall.flatMap(_.get("status")).flatMap(_.strOpt) match
        case Some(s) =>
          Right(LoaderJobState.fromStatus(s, ujson.write(ujson.Obj.from(overall.get))))
        case None =>
          Left(
            StorageError.Unexpected(
              Service.Neptune,
              200,
              "NoStatus",
              s"no overallStatus for $loadId"
            )
          )
    catch case NonFatal(e) => Left(AwsErrors.neptune(e))
