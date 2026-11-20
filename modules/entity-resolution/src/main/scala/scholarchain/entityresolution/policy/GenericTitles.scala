package scholarchain.entityresolution.policy

import scholarchain.entityresolution.TextFold

/**
 * Generic or boilerplate work titles, list [[Version]] (Phase 11 human ruling 1, policy `er-v4`).
 *
 * A title is generic when its folded form ([[TextFold.fold]]: lower case, diacritics and
 * punctuation removed, hyphens and apostrophes deleted) is exactly one entry of [[Folded]]. Only
 * the whole title is compared: `Introduction` is generic, `Introduction to graph mining` is not.
 *
 * Such titles are shared by many unrelated works (every journal issue has an `Editorial`), so a
 * title match between them is no evidence of one work. [[MatchPolicy]] therefore never merges a
 * work pair on title evidence when either title is generic (rule `GENERIC_TITLE_NO_MERGE`); see the
 * `er-v4` amendment there and in `modules/entity-resolution/POLICY-AMENDMENTS.md`.
 *
 * The list is policy, not a tunable threshold, so it lives with the policy code and its amendment
 * record. Changing it changes [[Version]] and the supplementary feature set version.
 */
object GenericTitles:
  val Version: String = "gtl-v1"

  /** The list as written in the policy record (display form). */
  val Listed: Vector[String] = Vector(
    "Editorial",
    "Guest Editorial",
    "Editorial Note",
    "Editor's Note",
    "Editors' Note",
    "From the Editor",
    "Letter from the Editor",
    "Guest Editors' Introduction",
    "Introduction to the Special Issue",
    "Preface",
    "Foreword",
    "Introduction",
    "Front Matter",
    "Frontmatter",
    "Back Matter",
    "Erratum",
    "Errata",
    "Corrigendum",
    "Correction",
    "Addendum",
    "Retraction",
    "Retraction Notice",
    "In Memoriam",
    "Obituary",
    "Message from the Chairs",
    "Message from the Chair",
    "Message from the General Chair",
    "Message from the General Chairs",
    "Message from the Program Chair",
    "Message from the Program Chairs",
    "Message from the Program Committee Chairs",
    "Message from the Conference Chairs",
    "Welcome Message",
    "Table of Contents",
    "Contents",
    "Author Index",
    "Subject Index",
    "Index",
    "Reviewers",
    "List of Reviewers",
    "Acknowledgment to Reviewers",
    "Acknowledgement to Reviewers",
    "Editorial Board",
    "Committees",
    "Organizing Committee",
    "Program Committee",
    "Title Page",
    "Copyright Page",
    "Call for Papers",
    "Announcement",
    "Announcements",
    "Keynote",
    "Keynote Address",
    "Invited Talk",
    "Panel"
  )

  /** The folded forms that are compared. */
  val Folded: Set[String] = Listed.map(TextFold.fold).toSet

  /** Whether `title`, folded, is exactly a listed generic title. Blank or `null` is not generic. */
  def isGeneric(title: String): Boolean =
    val f = TextFold.fold(title)
    f.nonEmpty && Folded.contains(f)

  /** Whether an already folded title is a listed generic title. */
  def isGenericFolded(folded: String): Boolean =
    folded != null && folded.nonEmpty && Folded.contains(folded)
