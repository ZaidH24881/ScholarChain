package scholarchain.entityresolution

/**
 * Pure, symmetric string and set similarities used by the match features. All results lie in
 * `[0, 1]`. Two empty inputs compare as 0, never 1: absence of information is not agreement.
 * Strings are compared by Unicode code point, not by UTF-16 unit.
 */
object Similarity:

  /** Jaccard index `|a ∩ b| / |a ∪ b|`; 0 when both sets are empty. */
  def jaccard[A](a: Set[A], b: Set[A]): Double =
    val union = (a union b).size
    if union == 0 then 0.0 else (a intersect b).size.toDouble / union.toDouble

  private def codePoints(s: String): Array[Int] =
    if s == null then Array.emptyIntArray else s.codePoints().toArray

  /** Jaro similarity; 0 when either string is empty. */
  def jaro(x: String, y: String): Double =
    val a = codePoints(x)
    val b = codePoints(y)
    if a.isEmpty || b.isEmpty then 0.0
    else if java.util.Arrays.equals(a, b) then 1.0
    else
      val window   = math.max(0, math.max(a.length, b.length) / 2 - 1)
      val aMatched = new Array[Boolean](a.length)
      val bMatched = new Array[Boolean](b.length)
      var matches  = 0
      var i        = 0
      while i < a.length do
        val lo    = math.max(0, i - window)
        val hi    = math.min(b.length - 1, i + window)
        var j     = lo
        var found = false
        while !found && j <= hi do
          if !bMatched(j) && a(i) == b(j) then
            aMatched(i) = true
            bMatched(j) = true
            matches += 1
            found = true
          j += 1
        i += 1
      if matches == 0 then 0.0
      else
        var transpositions = 0
        var k              = 0
        i = 0
        while i < a.length do
          if aMatched(i) then
            while !bMatched(k) do k += 1
            if a(i) != b(k) then transpositions += 1
            k += 1
          i += 1
        val m = matches.toDouble
        (m / a.length + m / b.length + (m - transpositions / 2.0) / m) / 3.0

  /**
   * Jaro-Winkler similarity with prefix scale 0.1 and a common-prefix cap of 4 code points (the
   * standard parameters, fixed by the feature-set version). The score is symmetrized as the maximum
   * of both argument orders, so `jaroWinkler(x, y) == jaroWinkler(y, x)` exactly.
   */
  def jaroWinkler(x: String, y: String): Double =
    def one(p: String, q: String): Double =
      val j = jaro(p, q)
      val a = codePoints(p)
      val b = codePoints(q)
      var l = 0
      while l < 4 && l < a.length && l < b.length && a(l) == b(l) do l += 1
      j + l * 0.1 * (1.0 - j)
    math.max(one(x, y), one(y, x))

  /** Levenshtein edit distance over code points. */
  def levenshtein(x: String, y: String): Int =
    val a = codePoints(x)
    val b = codePoints(y)
    if a.isEmpty then b.length
    else if b.isEmpty then a.length
    else
      var prev = Array.tabulate(b.length + 1)(identity)
      var cur  = new Array[Int](b.length + 1)
      var i    = 1
      while i <= a.length do
        cur(0) = i
        var j = 1
        while j <= b.length do
          val cost = if a(i - 1) == b(j - 1) then 0 else 1
          cur(j) = math.min(math.min(cur(j - 1) + 1, prev(j) + 1), prev(j - 1) + cost)
          j += 1
        val t = prev
        prev = cur
        cur = t
        i += 1
      prev(b.length)

  /** `1 - levenshtein / max(length)`; 0 when either string is empty. */
  def levenshteinSimilarity(x: String, y: String): Double =
    val la = if x == null then 0 else TextFold.codePointLength(x)
    val lb = if y == null then 0 else TextFold.codePointLength(y)
    if la == 0 || lb == 0 then 0.0
    else 1.0 - levenshtein(x, y).toDouble / math.max(la, lb).toDouble
