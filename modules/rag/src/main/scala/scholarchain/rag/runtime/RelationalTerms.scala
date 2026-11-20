package scholarchain.rag.runtime

import java.util.regex.Pattern
import scala.util.matching.Regex

// The lexical backstop of rule R5b (Phase 11 B04-1; precision repair B16a-1 and B16a-2, work
// order 17; coverage repair B20-1 to B20-3, work order 21). It finds, on [[NameFold.fold]] text
// (lower case, letters and digits, single spaces, joiners such as `-` and `'` removed, so
// "co-wrote" is "cowrote" and "Ada Lovelace's" is "ada lovelaces"), the phrases by which a
// SEMANTIC_DESCRIPTION would state a relational or graph fact.
//
// Design: a research-area noun is never a graph assertion on its own ("neural networks", "edge
// computing", "community detection", "pathology", "ranking functions", "graph clustering",
// "shortest path algorithms"). Words are matched whole, never as prefixes. Graph-role and metric
// nouns count in a frame that makes them a property of a person or of the graph, and not when a
// topical noun follows ("her community detection methods") or a topical modifier precedes ("her
// neural networks"):
//   - a possessive: her, his, their, its, or a bundle name or name token followed by "s" (the
//     folded "Ada Lovelace's", "Lovelace's"), with at most one modifier ("Ada Lovelace's research
//     community", "her degree" unless "in", "from", "at", or "of" follows);
//   - a definite article: "the network", "the giant component", "the centre of the coauthorship
//     graph" ("the network of ..." and "the <field> community" do not count);
//   - a location or membership: "in the giant connected component", "belongs to a cluster",
//     "part of a tight community", "is a hub";
//   - a metric adjective: "a high degree" (not "a high degree of parallelism"), "high betweenness
//     centrality", "highly central";
//   - rank as a verb: "ranks highly", "ranks among", "ranked first", "was ranked by".
// Superlatives count as whole words ("strongest", "most central", "top researcher"), except the
// fixed non-ranking phrases "most of", "mostly" (a different word), "on top of", and "leading to".
// Coauthorship, collaboration, co- verbs, colleague terms, and possessive advisor or student terms
// always count. Shared work ("worked with", "published with") and advisor verbs ("advised",
// "supervised", "mentored") count only before a person reference: a bundle name, a pronoun, a
// people noun (colleagues, coauthors, students, researchers), or, in the raw text, a capitalized
// word (an unknown name). "studied under" always counts.
//
// It remains a deliberately fail-closed backstop: a descriptive sentence that uses one of these
// constructions is removed, never verified; and it is lexical, so a paraphrase outside the list
// is not caught. Every relational statement belongs in a graph-fact claim kind, which the verifier
// checks against graph facts. Known residual classes (recorded risk, narrowed by R5a, R7, and the
// researcher-ID check):
//   - false negatives: a graph-role noun with no frame above ("Networks of this size suit her", "a
//     community around her"); a metric noun with an unlisted adjective or after a verb ("she
//     scores well on centrality"); a name possessive written with a name that is not in the bundle
//     ("Howard Aiken's network"); a shared-work or advisor verb before an uncapitalized unknown
//     name or before a person noun more than two words away; shared work separated from "with" by
//     more than three words ("worked for many years on compilers with him"); relation paraphrases
//     outside the list ("shares a lab with", "her circle", "one of her protégés" is caught, "her
//     academic family" is not); counts written as words ("dozens of coauthors" is caught only by
//     "coauthors");
//   - false positives (fail closed): a capitalized topic after a shared-work verb ("works with
//     Spark"); "top conferences"; "industry partners"; "her network of sensors"; "a member of the
//     database community"; "the network" or "the cluster" as a computing resource without a listed
//     modifier ("ran on the cluster"); a modifier outside the topical list before a role noun
//     ("her peer-to-peer networks").
object RelationalTerms:
  // Nouns that follow a graph-role noun when the phrase names a research area, not a role.
  private val TopicNext: String = Vector(
    "detection",
    "structures?",
    "discovery",
    "search",
    "analys[ie]s",
    "computing",
    "learning",
    "mining",
    "algorithms?",
    "models?",
    "modeling",
    "methods?",
    "theory",
    "design",
    "flows?",
    "science",
    "layers?",
    "protocols?",
    "security",
    "embeddings?",
    "clustering",
    "classification",
    "optimization",
    "quer(?:y|ies)",
    "processing",
    "systems?",
    "architectures?",
    "traffic",
    "measures?",
    "metrics?",
    "problems?",
    "decomposition",
    "partitioning",
    "estimation",
    "prediction",
    "inference",
    "tasks?",
    "functions?",
    "data",
    "databases?",
    "stack",
    "topology",
    "engineering",
    "sequences?",
    "distributions?",
    "polynomials?",
    "bounds?",
    "graphs?",
    "effects?",
    "properties",
    "dynamics",
    "research",
    "frameworks?",
    "librar(?:y|ies)",
    "tools?",
    "interfaces?",
    "software",
    "technolog(?:y|ies)"
  ).mkString("(?! (?:", "|", ")\\b)")

  // Modifiers that make a following role noun a research area ("neural networks", "sensor
  // networks", "the Hadoop cluster"). A frame modifier may not be one of them.
  private val TopicMod: String = Vector(
    "neural",
    "deep",
    "sensor",
    "wireless",
    "convolutional",
    "recurrent",
    "bayesian",
    "belief",
    "computer",
    "mobile",
    "optical",
    "overlay",
    "software",
    "road",
    "power",
    "biological",
    "gene",
    "protein",
    "metabolic",
    "petri",
    "communications?",
    "vehicular",
    "cellular",
    "mesh",
    "transport(?:ation)?",
    "hadoop",
    "spark",
    "gpu",
    "hpc",
    "compute",
    "computing",
    "server",
    "kubernetes",
    "cloud",
    "storage",
    "distributed",
    "graph",
    "spiking",
    "generative",
    "adversarial",
    "residual",
    "transformer",
    "feedforward",
    "artificial",
    "quantum",
    "complex"
  ).mkString("(?!(?:", "|", ")\\b)")

  // One frame modifier word that is not a topical modifier.
  private val Mod: String = s"(?:$TopicMod[a-z0-9]+ )"

  // Graph-role nouns after a possessive.
  private val RoleNoun: String =
    "(?:networks?|communit(?:y|ies)|components?|clusters?|neighbou?r(?:s|hoods?)?|bridges?" +
      "|centrality|coreness|k ?cores?|rank|rankings?|hubs?|connections?|ties)"

  // Graph-role nouns after a definite article or a location (the field sense of "community" is
  // common in profiles, "the database community", so it counts only with a possessive, "same",
  // "as", a membership verb, or a graph modifier).
  private val FrameNoun: String =
    "(?:networks?|components?|clusters?|neighbou?rhoods?|k ?cores?|centrality|coreness|rankings?" +
      "|hubs?)"

  private val MetricNoun: String =
    "(?:degree|centrality|betweenness|closeness|coreness|pagerank|eigenvector centrality)"

  private val People: String =
    "(?:coauthors?|collaborators?|colleagues?|students?|advis(?:or|er|ee)s?|mentors?|mentees?" +
      "|supervisors?|peers?|partners?)"

  // The token that replaces a bundle name in the folded text ([[find]]); NameFold output has no
  // such word in ordinary text, and a model that writes it only removes its own claim.
  val PersonToken: String = "xxpersonxx"

  private val PersonNoun: String =
    s"(?:[a-z0-9]+ ){0,2}(?:$PersonToken|$People|researchers?|scientists?|scholars?|authors?" +
      "|people|engineers?|mathematicians?|physicists?)\\b"

  // "her" as an object pronoun (followed by a preposition or the end), not as a determiner.
  private val HerObject: String =
    "her(?= $| (?:on|in|at|for|and|since|during|from|over|between|until|before|after|to|as|while" +
      "|of)\\b)"

  private val PersonRef: String =
    s"(?:$PersonToken\\b|him\\b|them\\b|us\\b|each other\\b|one another\\b|others\\b|someone\\b" +
      s"|$HerObject|$PersonNoun)"

  private val StaticPossessive = "(?:her|his|their|its)"

  private def r(s: String): Regex = s.r

  // The patterns that do not depend on the bundle names; [[find]] returns every match.
  val Patterns: Vector[Regex] = Vector(
    // coauthorship and co- verbs: coauthor, co author, cowrote, cowritten, copublished, coedited,
    // cosupervised, coadvised, coinvented, cofounded, codeveloped, coorganized, coinvestigator
    r(
      "\\bco ?(?:author|wr[io]t|publish|edit|invent|supervis|advis|found|develop|creat|organi[sz]" +
        "|chair|investigat)[a-z0-9]*"
    ),
    // collaboration (the adjective "collaborative", as in collaborative filtering, is a topic,
    // except before a relation noun)
    r("\\bcollaborat(?:e|ed|es|ing|ion|ions|or|ors|ively)\\b"),
    r(
      "\\bcollaborative (?:relationships?|ties?|links?|partnerships?|history|histories" +
        "|projects? with|works? with|papers? with)\\b"
    ),
    r(
      "\\b(?:working|professional|close|longstanding|long standing|mentoring|advisory)" +
        " relationships?\\b"
    ),
    r(s"\\b(?:relationships?|ties?|links?|connections?) (?:with|to) $PersonRef"),
    r("\\bpartner(?:s|ed|ing|ship|ships)?\\b"),
    // joint work (a "joint embedding" or "joint inference" is a topic)
    r("\\bjointly\\b"),
    r("\\bjoint (?:papers?|works?|publications?|authorship|projects?|research|articles?)\\b"),
    r("\\btogether with\\b"),
    r("\\balongside\\b"),
    r("\\bteamed\\b"),
    r("\\bteam(?:s|ing)? up\\b"),
    // shared-work phrases: "published ... with <person>", "worked with <person>", "wrote a paper
    // with <person>", "worked together" ("her work deals with query optimization" is a topic)
    r(s"\\b(?:publish|work|wrote|written|paper|team)[a-z]*(?: [a-z0-9]+){0,3} with $PersonRef"),
    r("\\b(?:publish|work|wrote|written|paper|team)[a-z]*(?: [a-z0-9]+){0,3} together\\b"),
    // superlatives, whole words only
    r("\\b(?:strongest|highest|largest|biggest|greatest)\\b"),
    r(
      "\\bmost\\b(?! (?:of|notably|recent|recently|often|commonly|frequently|likely|widely" +
        "|importantly)\\b)"
    ),
    r("(?<! on )\\btop\\b(?! of\\b)"),
    r("\\bleading\\b(?! to\\b)"),
    // rank: "ranked first", "ranks among", "ranks highly", "first-ranked" ("ranking functions" and
    // "learning to rank" are topics)
    r(
      "\\branked\\b(?! (?:retrieval|lists?|quer(?:y|ies)|results?|sets?|data|preferences" +
        "|choices?|outputs?)\\b)"
    ),
    r("\\b(?:first|second|third|top|highest|lowest)ranked\\b"),
    r(
      "\\brank(?:s|ing)? (?:first|second|third|fourth|fifth|last|top|highest|lowest|among|above" +
        "|below|ahead|behind|number)\\b"
    ),
    r(
      "\\brank(?:s|ing)? (?:very |quite |consistently |relatively |fairly )?(?:highly|high|well" +
        "|low|lowly|poorly|near|close)\\b"
    ),
    r("\\branks (?:in|at|within|as|among)\\b"),
    // a definite graph role: "the network", "the giant component", "the centre of the graph"
    // (not "the network of ...", not "the neural network", not "the network security group")
    r(s"\\b(?:the|this|that) $Mod?$FrameNoun\\b(?! of\\b)$TopicNext"),
    r(
      "\\b(?:cent(?:er|re)|core|periphery|edge|heart|hub|middle|fringe|outskirts) of (?:the|this" +
        s"|that|a|an|her|his|their|its) $Mod?(?:networks?|graphs?|communit(?:y|ies)|components?" +
        s"|clusters?)\\b$TopicNext"
    ),
    // location and membership: "in the giant connected component", "belongs to a cluster of ...",
    // "part of a tight community"
    r(
      s"\\b(?:in|into|within|inside|outside|across) (?:a|an|one|the|this|that) $Mod{0,2}" +
        s"$FrameNoun\\b$TopicNext"
    ),
    r(
      "\\b(?:belongs? to|belonged to|belonging to|members? of|part of|joined|joins) (?:a|an|one" +
        s"|the|this|that) $Mod{0,2}(?:$FrameNoun|communit(?:y|ies))\\b$TopicNext"
    ),
    r(
      "\\b(?:detected|louvain|leiden|coauthorship|coauthor|collaboration|home|giant|dense|densest" +
        s"|tight|tightly knit|tightknit) communit(?:y|ies)\\b$TopicNext"
    ),
    r("\\bgiant (?:connected )?components?\\b"),
    // a metric of a person: "a high degree" (not "a high degree of parallelism"), "high
    // betweenness centrality", "highly central"
    r(
      "\\b(?:high|higher|low|lower|lowest|large|larger|small|smaller|maximum|minimum|max|min" +
        "|strong|weak|weighted|total|overall|average|top|node|vertex) (?:[a-z]+ )?" +
        s"$MetricNoun\\b(?! (?:of|in|from|at)\\b)$TopicNext"
    ),
    r("\\b(?:highly|very|quite|more|less|least|fairly|extremely|most) central\\b"),
    r("\\bcentral (?:figure|hub|node|position|player|researcher|member|person|actor)s?\\b"),
    // community, component, cluster, and core membership
    r(
      "\\bsame (?:communit(?:y|ies)|components?|clusters?|networks?|k ?cores?|cores?" +
        "|neighbou?rhoods?)\\b"
    ),
    r("\\b(?:communit(?:y|ies)|components?|clusters?) as\\b"),
    r("\\b(?:in|of) the (?:innermost |inner |main |densest )?k ?cores?\\b"),
    r("\\b(?:innermost|densest) core\\b"),
    // bridge and hub roles ("bridges the gap between theory and practice" is not caught)
    r("\\bbridg(?:e|es|ed|ing) between\\b"),
    r("\\bbridg(?:e|ing) (?:scores?|roles?|nodes?|positions?|researchers?|figures?)\\b"),
    r("\\bbridg(?:e|es|ed|ing)(?: [a-z0-9]+){0,2} (?:communities|clusters|components)\\b"),
    r(
      "\\b(?:as|is|was|are|were) (?:a|an|the) (?:[a-z0-9]+ )?(?:bridges?|hubs?|brokers?" +
        "|connectors?|gatekeepers?)\\b"
    ),
    // connections, paths, edges, hops, neighbours
    r("\\bconnect(?:ed|s|ion|ions|ing)? (?:to|with|between)\\b"),
    r(s"\\bconnect(?:s|ed|ing)? $PersonRef"),
    r("\\b(?:well|highly|closely|directly|indirectly|strongly|best|most) connected\\b"),
    r(
      "\\b(?:many|numerous|several|few|strong|close|direct|indirect|dense|extensive|wide|broad" +
        "|most|more|fewer) connections?\\b"
    ),
    r("\\b(?:shortest )?paths? (?:from|between)\\b"),
    r(s"\\bpaths? to $PersonRef"),
    r("\\bedges? (?:between|with)\\b"),
    r(s"\\bedges? (?:to|from) $PersonRef"),
    r("\\bhops? (?:from|to|away)\\b"),
    r("\\bdegrees? of separation\\b"),
    r("(?<!nearest )\\bneighbou?r(?:s|hoods?)? of\\b"),
    r("\\b(?:direct|immediate|graph|network|coauthor|collaboration) neighbou?r(?:s|hoods?)?\\b"),
    r(
      "\\b(?:in|across|within|throughout) (?:the|this|her|his|their) (?:whole |entire |coauthor " +
        s"|coauthorship |collaboration |research |scholarly |academic )?(?:network|graph)\\b$TopicNext"
    ),
    // advisor, student, colleague relations: "advised <person>", "studied under", "advised by"
    r("\\bcolleagues?\\b"),
    r("\\b(?:advis(?:or|er)s?|supervisors?|mentors?) (?:of|to|was|is|were)\\b"),
    r("\\b(?:advised|supervised|mentored|trained) by\\b"),
    r(s"\\b(?:advis|supervis|mentor)(?:e|ed|es|s|ing)? $PersonRef"),
    r("\\b(?:studied|studies|studying|trained|apprenticed) under\\b"),
    r("\\bunder (?:the )?(?:supervision|guidance|mentorship|direction|tutelage) of\\b"),
    r("\\b(?:advisees?|mentees?|proteges?)\\b"),
    r("\\b(?:doctoral|phd|thesis|former|graduate) (?:advis(?:or|er)s?|supervisors?|mentors?)\\b"),
    r("\\bstudents? (?:of|under)\\b"),
    r("\\bassociates? (?:of|with)\\b"),
    r("\\bpostdoc(?:s|toral)? (?:with|under)\\b")
  )

  // The patterns that use a possessive, which includes the bundle names' possessive forms.
  private def possessivePatterns(poss: String): Vector[Regex] = Vector(
    // a possessive graph role or relation ("her network is dense", "Ada Lovelace's community",
    // "her research community"), unless a topical noun follows ("her community detection
    // methods") or a topical modifier precedes ("her neural networks")
    r(s"\\b$poss (?:own )?$Mod?$RoleNoun\\b$TopicNext"),
    // a possessive degree ("her degree is high"), not an academic degree ("her degree in physics",
    // "her PhD degree")
    r(
      s"\\b$poss (?:own |node |weighted |total )?degree\\b(?! (?:in|from|at|of|programs?|studies" +
        "|thesis|courses?)\\b| (?:is|was) (?:in|from|at|awarded|earned|conferred|obtained" +
        "|completed)\\b)"
    ),
    // possessive people ("his students", "Charles Babbage's student", "her doctoral advisor")
    r(
      s"\\b$poss (?:closest |close |frequent |former |main |regular |doctoral |phd )?" +
        s"$People\\b"
    )
  )

  // Raw-text patterns (before folding): a shared-work or advisor verb followed by a capitalized
  // word, which is read as a person name that is not in the bundle ("worked with John Smith").
  private val RawPatterns: Vector[Regex] = Vector(
    r(
      "(?i:\\b(?:publish|work|wrote|written|paper|team)\\p{L}*(?:[\\s,]+[\\p{L}\\p{N}'’-]+){0,3}?" +
        "[\\s,]+with)\\s+\\p{Lu}\\p{L}*"
    ),
    r("(?i:\\b(?:advis|supervis|mentor)\\p{L}*)\\s+\\p{Lu}\\p{L}*")
  )

  private def possessiveOf(folded: Vector[String]): String =
    val tokens = folded.flatMap(_.split(' ')).filter(t => t.length >= 2 && t.exists(_.isLetter))
    val forms  = (folded ++ tokens).distinct.sortBy(-_.length).map(n => Pattern.quote(n + "s"))
    if forms.isEmpty then StaticPossessive
    else forms.mkString("(?:her|his|their|its|", "|", ")")

  // Every relational phrase of `text`. Matching runs on the [[NameFold.fold]] form, in which each
  // given (bundle researcher) name is replaced by [[PersonToken]] first, so a name such as "Ada
  // Most" or "Edgeworth" is not read as a term but "worked with Ada Most" is still a shared work;
  // the folded possessive of a name or name token ("ada lovelaces", "lovelaces") is a possessive.
  // The raw text is also checked for a shared-work or advisor verb before a capitalized word.
  def find(text: String, names: Iterable[String]): Vector[String] =
    val folded = names.toVector.map(NameFold.fold).filter(_.nonEmpty).distinct.sortBy(-_.length)
    val start  = " " + NameFold.fold(text) + " "
    val t      = folded.foldLeft(start)((t, n) => t.replace(s" $n ", s" $PersonToken "))
    val all    = Patterns ++ possessivePatterns(possessiveOf(folded))
    val raw    = if text == null then Vector.empty else RawPatterns.flatMap(_.findAllIn(text))
    all.flatMap(_.findAllIn(t)) ++ raw
