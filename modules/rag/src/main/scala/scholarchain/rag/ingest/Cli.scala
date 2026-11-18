package scholarchain.rag.ingest

import java.nio.file.{Path, Paths}

/** `--name value` options and `--flag` switches; anything else is refused. */
final case class Cli(options: Map[String, String], flags: Set[String]):
  def path(name: String): Either[String, Path] =
    options.get(name).map(Paths.get(_)).toRight(s"--$name <dir> is required")
  def optPath(name: String): Option[Path]            = options.get(name).map(Paths.get(_))
  def str(name: String): Option[String]              = options.get(name)
  def int(name: String): Either[String, Option[Int]] =
    options.get(name) match
      case None    => Right(None)
      case Some(s) =>
        s.toIntOption.filter(_ >= 0).map(Some(_)).toRight(s"--$name must be a whole number")
  def long(name: String): Either[String, Option[Long]] =
    options.get(name) match
      case None    => Right(None)
      case Some(s) =>
        s.toLongOption.filter(_ >= 0).map(Some(_)).toRight(s"--$name must be a whole number")

object Cli:
  def parse(
      args: Seq[String],
      optionNames: Set[String],
      flagNames: Set[String]
  ): Either[String, Cli] =
    @scala.annotation.tailrec
    def go(rest: List[String], acc: Cli): Either[String, Cli] = rest match
      case Nil                                                              => Right(acc)
      case a :: tail if a.startsWith("--") && flagNames.contains(a.drop(2)) =>
        go(tail, acc.copy(flags = acc.flags + a.drop(2)))
      case a :: v :: tail
          if a.startsWith("--") && optionNames.contains(a.drop(2)) && !v.startsWith("--") =>
        if acc.options.contains(a.drop(2)) then Left(s"$a is given twice")
        else go(tail, acc.copy(options = acc.options + (a.drop(2) -> v)))
      case a :: _ if a.startsWith("--") && optionNames.contains(a.drop(2)) =>
        Left(s"$a needs a value")
      case a :: _ => Left(s"unknown argument '$a'")
    go(args.toList, Cli(Map.empty, Set.empty))
