// JDK guard for the ScholarChain build (owner: build-engineer).
//
// The build must run on JDK 17: the EMR release `emr-spark-8.0.0` runs Spark
// and Hadoop on Amazon Corretto 17 (see Versions.emrRelease). build.sbt calls
// `JdkGuard.enforce()` from `Global / onLoad`, so every sbt task (check, fmt,
// packageJobs, ...) fails at build load time on any other JDK.
//
// Accepted format: the JVM system property `java.specification.version` must
// be exactly the string "17" (Versions.javaRelease). JDK 9 and newer report the
// bare major number there ("11", "17", "21"); JDK 8 reports "1.8". A full
// runtime version such as "17.0.1" is never a specification version and is
// rejected. No environment variable is read.
//
// Plain Scala 2.12, no sbt API, so the predicate stays a pure function.
object JdkGuard {

  /** The only accepted `java.specification.version`. */
  val requiredMajor: String = Versions.javaRelease

  /** Pure predicate: true only when `specVersion` is exactly the required major ("17"). */
  def isSupported(specVersion: String): Boolean =
    specVersion != null && specVersion == requiredMajor

  /** The failure message for an unsupported JDK. */
  def message(specVersion: String, javaVersion: String, javaHome: String): String =
    s"ScholarChain requires JDK $requiredMajor (the ${Versions.emrRelease} runtime is Amazon " +
      s"Corretto $requiredMajor), but sbt is running on java.version=$javaVersion " +
      s"(java.specification.version=$specVersion) from java.home=$javaHome. " +
      s"Fix: point JAVA_HOME at a JDK $requiredMajor installation (for example Corretto " +
      s"$requiredMajor or Temurin $requiredMajor) and start sbt again."

  /** Cases the predicate must accept and reject; checked by the `verifyJdkGuard` task. */
  val accepted: Seq[String] = Seq("17")
  val rejected: Seq[String] = Seq("11", "21", "1.8", "17.0.1", "", " 17", "17 ", "170")

  /** Problems with the predicate itself; empty when every case behaves as documented. */
  def selfTestFailures: Seq[String] =
    accepted.filterNot(isSupported).map(v => s"predicate rejects '$v', expected accept") ++
      rejected.filter(isSupported).map(v => s"predicate accepts '$v', expected reject") ++
      (if (isSupported(null)) Seq("predicate accepts null, expected reject") else Seq.empty)

  /** Throws with `message` unless the running JVM is JDK 17. */
  def enforce(): Unit = {
    val spec = System.getProperty("java.specification.version")
    if (!isSupported(spec))
      throw new IllegalStateException(
        message(spec, System.getProperty("java.version"), System.getProperty("java.home"))
      )
  }
}
