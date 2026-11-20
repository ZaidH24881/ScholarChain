package scholarchain.rag.schema

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.util.control.NonFatal

/**
 * A strict JSON Schema validator for the subset of draft 2020-12 that the rag schemas under
 * `prompts/schemas/` use: `type` (one or a list), `properties`, `required`, `additionalProperties`
 * (boolean or schema), `enum`, `const`, `minLength`/`maxLength` (in code points), `pattern`
 * (unanchored, as the specification says), `minimum`/`maximum`, `items`, `minItems`/`maxItems`,
 * `uniqueItems`. Annotations (`$schema`, `$id`, `title`, `description`, `$comment`) are ignored.
 * Any other keyword makes the schema itself invalid, so a schema can never be checked less strictly
 * than it reads. Object keywords apply only to objects, array keywords only to arrays, and so on.
 * Error texts name only schema paths, schema keywords, and schema values, never a key or value of
 * the validated document, so they can be shown to a model in a retry note.
 */
final class JsonSchema private (val id: String, root: ujson.Value):
  def errors(v: ujson.Value): Vector[String] = JsonSchema.check(root, v, "$")

object JsonSchema:
  private val Annotations = Set("$schema", "$id", "title", "description", "$comment")
  private val Keywords    = Set(
    "type",
    "properties",
    "required",
    "additionalProperties",
    "enum",
    "const",
    "minLength",
    "maxLength",
    "pattern",
    "minimum",
    "maximum",
    "items",
    "minItems",
    "maxItems",
    "uniqueItems"
  )
  private val Types = Set("object", "array", "string", "integer", "number", "boolean", "null")

  def load(path: Path): Either[String, JsonSchema] =
    try parse(new String(Files.readAllBytes(path), StandardCharsets.UTF_8))
    catch case NonFatal(e) => Left(s"cannot read schema $path: ${e.getClass.getSimpleName}")

  def parse(text: String): Either[String, JsonSchema] =
    val js =
      try Right(ujson.read(text))
      catch case NonFatal(_) => Left("the schema is not JSON")
    for
      root <- js
      id   <- root.objOpt.flatMap(_.get("$id")).flatMap(_.strOpt).toRight("the schema has no $id")
      _    <- schemaErrors(root, "#") match
        case errs if errs.isEmpty => Right(())
        case errs                 => Left(errs.mkString("; "))
    yield new JsonSchema(id, root)

  /** Unknown keywords and malformed keyword values, recursively. */
  private def schemaErrors(s: ujson.Value, at: String): Vector[String] =
    s.objOpt match
      case None    => Vector(s"$at: a schema must be an object")
      case Some(o) =>
        val unknown = o.keys.filterNot(k => Keywords(k) || Annotations(k)).toVector.sorted
        val types   = o.get("type").toVector.flatMap {
          case ujson.Str(t) if Types(t)                                          => Vector.empty
          case ujson.Arr(ts) if ts.nonEmpty && ts.forall(_.strOpt.exists(Types)) => Vector.empty
          case other => Vector(s"$at/type: unsupported type $other")
        }
        val nested =
          o.get("properties").toVector.flatMap(_.objOpt.toVector.flatMap(_.toVector)).flatMap {
            (k, v) => schemaErrors(v, s"$at/properties/$k")
          } ++
            o.get("items").toVector.flatMap(schemaErrors(_, s"$at/items")) ++
            o.get("additionalProperties").toVector.flatMap {
              case ujson.Bool(_) => Vector.empty
              case v             => schemaErrors(v, s"$at/additionalProperties")
            }
        val patterns = o.get("pattern").toVector.flatMap { p =>
          try
            p.str.r
            Vector.empty
          catch case NonFatal(_) => Vector(s"$at/pattern: not a regular expression")
        }
        unknown.map(k => s"$at: unsupported keyword '$k'") ++ types ++ nested ++ patterns

  private def typeOf(v: ujson.Value): Set[String] = v match
    case ujson.Obj(_)              => Set("object")
    case ujson.Arr(_)              => Set("array")
    case ujson.Str(_)              => Set("string")
    case ujson.Num(d) if d.isWhole => Set("integer", "number")
    case ujson.Num(_)              => Set("number")
    case ujson.Bool(_)             => Set("boolean")
    case ujson.Null                => Set("null")

  private def codePoints(s: String): Int = s.codePointCount(0, s.length)

  private[schema] def check(s: ujson.Value, v: ujson.Value, at: String): Vector[String] =
    val o        = s.obj
    val typeErrs = o.get("type").toVector.flatMap { t =>
      val allowed = t match
        case ujson.Arr(ts) => ts.map(_.str).toSet
        case x             => Set(x.str)
      Option
        .when((typeOf(v) & allowed).isEmpty)(
          s"$at: expected ${allowed.toSeq.sorted.mkString(" or ")}"
        )
        .toVector
    }
    if typeErrs.nonEmpty then typeErrs
    else
      val constErrs =
        o.get("const").toVector.flatMap(c => Option.when(c != v)(s"$at: must equal $c").toVector)
      val enumErrs = o
        .get("enum")
        .toVector
        .flatMap(e => Option.when(!e.arr.contains(v))(s"$at: not one of ${e}").toVector)
      val kindErrs = v match
        case ujson.Str(str) =>
          val n = codePoints(str)
          o.get("minLength").filter(m => n < m.num).map(m => s"$at: shorter than ${m.num.toInt}") ++
            o.get("maxLength")
              .filter(m => n > m.num)
              .map(m => s"$at: longer than ${m.num.toInt}") ++
            o.get("pattern")
              .filter(p => p.str.r.findFirstIn(str).isEmpty)
              .map(p => s"$at: does not match ${p.str}")
        case ujson.Num(d) =>
          o.get("minimum").filter(m => d < m.num).map(m => s"$at: below ${m.num}") ++
            o.get("maximum").filter(m => d > m.num).map(m => s"$at: above ${m.num}")
        case ujson.Arr(xs) =>
          o.get("minItems")
            .filter(m => xs.size < m.num)
            .map(m => s"$at: fewer than ${m.num.toInt} items") ++
            o.get("maxItems")
              .filter(m => xs.size > m.num)
              .map(m => s"$at: more than ${m.num.toInt} items") ++
            o.get("uniqueItems")
              .filter(u => u.bool && xs.distinct.size != xs.size)
              .map(_ => s"$at: items repeat") ++
            o.get("items")
              .toVector
              .flatMap(is => xs.toVector.zipWithIndex.flatMap((x, i) => check(is, x, s"$at[$i]")))
        case ujson.Obj(fields) =>
          val props: scala.collection.Map[String, ujson.Value] =
            o.get("properties").map(_.obj).getOrElse(Map.empty)
          val missing = o
            .get("required")
            .toVector
            .flatMap(_.arr.map(_.str))
            .filterNot(fields.contains)
            .map(k => s"$at: missing '$k'")
          // Keys outside `properties` are chosen by the validated document (for a model reply, by
          // the model), so errors never name them (Phase 11 B04b-7): an error counts them, and a
          // path through one reads `[additional]`.
          val unknown = fields.keys.filterNot(props.contains).size
          val extra   = o.get("additionalProperties") match
            case Some(ujson.Bool(false)) =>
              Option.when(unknown > 0)(s"$at: $unknown unexpected key(s)").toVector
            case Some(ujson.Bool(true)) | None => Vector.empty
            case Some(schema)                  =>
              fields.toVector
                .filterNot((k, _) => props.contains(k))
                .flatMap((_, x) => check(schema, x, s"$at[additional]"))
          val nested = fields.toVector.flatMap((k, x) =>
            props.get(k).toVector.flatMap(ps => check(ps, x, s"$at.$k"))
          )
          missing ++ extra ++ nested
        case _ => Vector.empty
      constErrs ++ enumErrs ++ kindErrs.toVector
