package scholarchain.hadoop

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.mapreduce.{Job, TaskAttemptID}
import org.apache.hadoop.mapreduce.lib.input.FileInputFormat
import org.apache.hadoop.mapreduce.task.TaskAttemptContextImpl
import scala.jdk.CollectionConverters.*
import scholarchain.core.*
import scholarchain.core.config.HadoopConfig
import scholarchain.hadoop.TestSupport.*
import scholarchain.hadoop.dblp.*
import scholarchain.hadoop.normalize.*

/** DBLP record scanning (records never split across mappers), parsing, and normalization. */
class DblpParserSuite extends munit.FunSuite:
  private val types = HadoopConfig.KnownDblpRecordTypes

  private def scanAll(
      bytes: Array[Byte],
      start: Long = 0L,
      end: Long = Long.MaxValue
  ): Vector[ScannedRecord] =
    val in = new ByteArrayInputStream(bytes, start.toInt, bytes.length - start.toInt)
    val sc = new DblpRecordScanner(in, start, end, types)
    Iterator.continually(sc.next()).takeWhile(_.isDefined).flatten.toVector

  private val excerpt   = sampleBytes("dblp/dblp-2026-11-01-excerpt.xml")
  private val synthetic = sampleBytes("dblp/dblp-synthetic-types.xml")

  private def keyOf(r: ScannedRecord): String =
    "key=\"([^\"]+)\"".r
      .findFirstMatchIn(new String(r.bytes, StandardCharsets.ISO_8859_1))
      .get
      .group(1)

  test("scanner: the real excerpt holds five complete incollection records in file order") {
    val rs = scanAll(excerpt)
    assertEquals(rs.map(_.recordType).distinct, Vector("incollection"))
    assertEquals(
      rs.map(keyOf),
      Vector(
        "reference/vision/X14bd",
        "reference/vision/Singh14",
        "reference/crc/AudzevichMRSTCAHWWPWDEE12",
        "reference/crc/HidaDLKGBTLLMVLRDKPB07",
        "reference/wiley/GurerLBDHCCGMPWSSCTG08"
      )
    )
    assert(rs.forall(_.terminated))
    rs.foreach { r =>
      val s = new String(r.bytes, StandardCharsets.ISO_8859_1)
      assert(s.startsWith("<incollection ") && s.endsWith("</incollection>"), s.take(60))
      assertEquals(
        new String(excerpt, r.offset.toInt, r.bytes.length, StandardCharsets.ISO_8859_1),
        s
      )
    }
  }

  test(
    "scanner: the synthetic file covers article, inproceedings, proceedings, and www; the comment is skipped"
  ) {
    assertEquals(
      scanAll(synthetic).map(_.recordType),
      Vector("article", "inproceedings", "proceedings", "www")
    )
  }

  test(
    "scanner: every split size gives every record exactly once and complete (no record is split)"
  ) {
    for file <- Seq(excerpt, synthetic) do
      val whole = scanAll(file).map(r => (r.offset, r.bytes.toVector))
      for size <- Seq(1, 2, 7, 64, 100, 333, 1000, file.length) do
        val splits =
          (0 until file.length by size).map(s => (s.toLong, math.min(file.length, s + size).toLong))
        val got = splits
          .flatMap((s, e) => scanAll(file, s, e))
          .map(r => (r.offset, r.bytes.toVector))
          .toVector
        assertEquals(got, whole, s"split size $size")
  }

  test("scanner: records concatenated without white space are separated") {
    val doc =
      "<dblp><article key=\"a/b/1\"><title>T1</title></article><inproceedings key=\"a/b/2\"><title>T2</title></inproceedings></dblp>"
    val rs = scanAll(doc.getBytes(StandardCharsets.UTF_8))
    assertEquals(rs.map(keyOf), Vector("a/b/1", "a/b/2"))
  }

  test(
    "scanner: an unterminated record is cut at the next record start and reported unterminated"
  ) {
    val doc =
      "<dblp><article key=\"a/b/1\"><title>T1</title><article key=\"a/b/2\"><title>T2</title></article></dblp>"
    val rs = scanAll(doc.getBytes(StandardCharsets.UTF_8))
    assertEquals(rs.map(_.terminated), Vector(false, true))
    assertEquals(rs.map(keyOf), Vector("a/b/1", "a/b/2"))
  }

  test("scanner: markup that only starts like a record element is not a record start") {
    val doc =
      "<dblp><!-- <article key=\"c/c/0\"> --><article key=\"a/b/1\"><title>x <i>y</i> <tt>z</tt></title><author>A</author></article><wwwx/></dblp>"
    val rs = scanAll(doc.getBytes(StandardCharsets.UTF_8))
    assertEquals(rs.map(keyOf), Vector("a/b/1"))
  }

  test("input format: Hadoop splits of a tiny max split size read every record exactly once") {
    val dir  = tempDir("dblp-splits")
    val file = dir.resolve("dblp.xml")
    java.nio.file.Files.write(file, excerpt)
    val conf = new Configuration()
    conf.set("fs.defaultFS", "file:///")
    conf.setLong(FileInputFormat.SPLIT_MAXSIZE, 128L)
    conf.setLong(FileInputFormat.SPLIT_MINSIZE, 1L)
    val job = Job.getInstance(conf)
    FileInputFormat.addInputPath(job, LocalRepo.hpath(file))
    val format = new DblpInputFormat
    val splits = format.getSplits(job).asScala.toVector
    assert(splits.size > 10, s"expected many splits, got ${splits.size}")
    val offsets = splits.flatMap { split =>
      val ctx    = new TaskAttemptContextImpl(job.getConfiguration, new TaskAttemptID())
      val reader = format.createRecordReader(split, ctx)
      reader.initialize(split, ctx)
      val out = Iterator
        .continually(reader.nextKeyValue())
        .takeWhile(identity)
        .map { _ =>
          (
            reader.getCurrentKey.get,
            new String(reader.getCurrentValue.copyBytes(), StandardCharsets.ISO_8859_1)
          )
        }
        .toVector
      reader.close()
      out
    }
    assertEquals(offsets.map(_._1), scanAll(excerpt).map(_.offset))
    assert(offsets.forall(_._2.endsWith("</incollection>")))
  }

  // ------------------------------------------------------------------ parsing and normalization

  private lazy val entities = DblpEntities.fromDtd(
    new String(sampleBytes("dblp/dblp-2023-06-28.dtd"), StandardCharsets.ISO_8859_1)
  )
  private lazy val parser = new DblpRecordParser(entities)

  private def records(bytes: Array[Byte]): Vector[(ScannedRecord, DblpRecord)] =
    val cs = XmlDeclaration.charset(bytes.take(1024))
    scanAll(bytes).map(r => (r, parser.parse(new String(r.bytes, cs)).fold(fail(_), identity)))

  private def normalized(bytes: Array[Byte], key: String): SourceEnvelope =
    val (sr, rec) = records(bytes).find(_._2.key.contains(key)).get
    val cs        = XmlDeclaration.charset(bytes.take(1024))
    val n         = new DblpNormalizer(settings()).normalize(
      rec,
      RawInput("datasets/samples/dblp/x.xml", Some(sr.offset), sr.bytes, new String(sr.bytes, cs))
    )
    n.result.fold(f => fail(s"$f"), identity)

  test("parser: the DTD entities are declared, so ISO-8859-1 entity names decode") {
    assert(entities.declarations.exists(_._1 == "ouml"))
    val (_, hida) =
      records(excerpt).find(_._2.key.contains("reference/crc/HidaDLKGBTLLMVLRDKPB07")).get
    assertEquals(hida.authors.size, 17)
    assertEquals(hida.authors(10).name, "Christof Vömel")
    assertEquals(hida.authors(12), DblpAuthor("E. Jason Riedy", Some("0000-0002-4345-4200")))
    assertEquals(hida.title, Some("Prospectus for a Dense Linear Algebra Software Library."))
    assertEquals(hida.year, Some("2007"))
    assertEquals(hida.booktitle, Some("Handbook of Parallel Computing"))
    assertEquals(hida.ees, Vector("https://doi.org/10.1201/9781420011296.ch29"))
    assertEquals(hida.crossref, Some("reference/crc/2007pc"))
  }

  test("parser: malformed XML is reported, not thrown") {
    assert(parser.parse("<article key=\"a/b\"><title>x</article>").isLeft)
  }

  test("normalizer: work ID from the resolver DOI, mentions in byline order with homonym kept") {
    val e = normalized(excerpt, "reference/crc/HidaDLKGBTLLMVLRDKPB07")
    val w = validOrThrow(e.work.get)
    assertEquals(w.workId, "doi:10.1201/9781420011296.ch29")
    assertEquals(w.sourceRecordId, "reference/crc/HidaDLKGBTLLMVLRDKPB07")
    assertEquals(w.venueId, Some("dblp-venue:reference/crc"))
    assertEquals(w.authors.size, 17)
    val gu = w.authors(4)
    assertEquals(gu.rawName, "Ming Gu 0002")
    assertEquals(gu.normalizedName, "ming gu")
    assertEquals(w.authors(12).sourceResearcherIds, Vector("orcid:0000-0002-4345-4200"))
    val person =
      e.links.find(l => l.kind == IdentifierKind.DblpPerson && l.subjectId == gu.mentionId).get
    assertEquals(person.normalizedValue, "Ming Gu 0002")
    assert(
      e.links.exists(l =>
        l.kind == IdentifierKind.DblpKey && l.normalizedValue == "reference/crc/HidaDLKGBTLLMVLRDKPB07"
      )
    )
    assert(
      e.links.exists(l =>
        l.kind == IdentifierKind.Doi && l.derivation == IdentifierDerivation.SourceField
      )
    )
    assertEquals(e.venues.map(_.name), Vector("Handbook of Parallel Computing"))
    e.links.foreach(validOrThrow(_))
  }

  test("normalizer: the venue type is the kind of venue, not the DBLP record type") {
    val chapter = normalized(excerpt, "reference/crc/HidaDLKGBTLLMVLRDKPB07")
    assertEquals(chapter.venues.map(_.venueType), Vector(Some("book")))
    val article = normalized(synthetic, "synthetic/journals/sj/AlphaB26")
    assertEquals(article.venues.map(_.venueType), Vector(Some("journal")))
    val paper = normalized(synthetic, "synthetic/conf/sc/AlphaGD26")
    assertEquals(paper.venues.map(_.venueType), Vector(Some("conference")))
    (chapter.venues ++ article.venues ++ paper.venues).foreach(validOrThrow(_))
    assertEquals(DblpNormalizer.venueType("proceedings"), Some("conference"))
    assertEquals(DblpNormalizer.venueType("book"), Some("book"))
    assertEquals(DblpNormalizer.venueType("phdthesis"), None)
    assertEquals(DblpNormalizer.venueType("www"), None)
  }

  test("normalizer: a DOI inside a publisher URL is a URL_DERIVED link and never the work ID") {
    val e = normalized(excerpt, "reference/crc/AudzevichMRSTCAHWWPWDEE12")
    assertEquals(e.work.get.workId, "dblp:reference/crc/AudzevichMRSTCAHWWPWDEE12")
    assertEquals(e.work.get.doi, None)
    val l = e.links.find(_.kind == IdentifierKind.Doi).get
    assertEquals(l.derivation, IdentifierDerivation.UrlDerived)
    assertEquals(l.normalizedValue, "10.1201/b16631-16")
    assertEquals(l.rawValue, "http://www.crcnetbase.com/doi/abs/10.1201/b16631-16")
  }

  test("normalizer: a record without authors is a valid work with an empty team") {
    val e = normalized(excerpt, "reference/vision/X14bd")
    assertEquals(validOrThrow(e.work.get).authors, Vector.empty)
  }

  test(
    "normalizer: an invalid ORCID check digit is dropped and counted; a repeated name stays two mentions"
  ) {
    val (sr, rec) = records(synthetic).find(_._2.key.contains("synthetic/conf/sc/AlphaGD26")).get
    val n         = new DblpNormalizer(settings()).normalize(
      rec,
      RawInput("x", Some(sr.offset), sr.bytes, new String(sr.bytes, StandardCharsets.ISO_8859_1))
    )
    val w = n.result.toOption.get.work.get
    assert(n.notes.contains(Notes.MalformedIdentifier))
    assertEquals(
      w.authors.map(_.rawName),
      Vector("Synthetic Alpha", "Synthetic Gamma", "Synthetic Delta", "Synthetic Alpha")
    )
    assert(w.authors.forall(_.sourceResearcherIds.isEmpty))
    assertEquals(w.authors.map(_.mentionId).distinct.size, 4)
  }

  test("normalizer: www Home Page records are person records") {
    val (_, rec) = records(synthetic).find(_._2.recordType == "www").get
    assert(new DblpNormalizer(settings()).isPersonRecord(rec))
  }

  test(
    "normalizer: missing key, malformed key, missing title, and malformed year are distinct rejects"
  ) {
    val n                   = new DblpNormalizer(settings())
    val raw                 = RawInput.utf8("x", Some(0L), "<article/>")
    def reason(xml: String) =
      n.normalize(parser.parse(xml).fold(fail(_), identity), raw).result.left.toOption.map(_.reason)
    assertEquals(reason("<article><title>T</title></article>"), Some(RejectReason.MissingKey))
    assertEquals(
      reason("<article key=\"NoSlash\"><title>T</title></article>"),
      Some(RejectReason.MalformedKey)
    )
    assertEquals(reason("<article key=\"a/b/c\"></article>"), Some(RejectReason.MissingTitle))
    assertEquals(
      reason("<article key=\"a/b/c\"><title>T</title><year>20x6</year></article>"),
      Some(RejectReason.MalformedYear)
    )
  }

  test("ee classification: resolver DOI, arXiv, embedded DOI, and other links") {
    assertEquals(
      EeLink.classify("https://doi.org/10.1145/ABC"),
      EeLink.ResolverDoi("https://doi.org/10.1145/ABC", "10.1145/abc")
    )
    assertEquals(
      EeLink.classify("https://arxiv.org/abs/2101.00001v2"),
      EeLink.Arxiv("https://arxiv.org/abs/2101.00001v2", "2101.00001")
    )
    assertEquals(
      EeLink.classify("http://x.org/doi/abs/10.1201/b1-16"),
      EeLink.EmbeddedDoi("http://x.org/doi/abs/10.1201/b1-16", "10.1201/b1-16")
    )
    assertEquals(
      EeLink.classify("https://example.org/paper"),
      EeLink.Other("https://example.org/paper")
    )
  }
