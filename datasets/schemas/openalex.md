# OpenAlex: schema note

Owner: `dataset-engineer`. Manifest entry: `datasets.openalex` in `datasets/dataset-manifest.yaml`.
Schema note version: 2.0.1. Upstream: OpenAlex API work and author objects
(<https://help.openalex.org/api/authentication/>). Licence CC0 1.0 for every access path,
including the API. The access overview (<https://help.openalex.org/access/overview/>, last
updated 2026-11-03) states "However you get it, all the data is free and open under CC0."
The pricing page (<https://help.openalex.org/access/pricing/>, last updated 2026-11-03)
states "Every record is released under a CC0 public-domain license" and "All OpenAlex data
is free". Both pages were verified by orchestrator WebFetch on 2026-11-12, accepted by human
ruling (work order 11b, `docs/agent-runs/phase-03/rulings-07.md` item 1).

Access (human ruling 3, 2026-11-12, `docs/agent-runs/phase-03/rulings-03.md`): the OpenAlex
API with a free API key. No snapshot is downloaded. The key is held in AWS Secrets Manager;
the manifest records only a placeholder reference. The human-run `fetch-openalex.sh` reads
it from the environment variable `OPENALEX_API_KEY` and sends it as an
`Authorization: Bearer` header (the API also accepts an `api_key` query parameter, which
ScholarChain does not use, so the key never appears in a URL or log).

Samples: `datasets/samples/openalex/works.jsonl` (4 works) and
`datasets/samples/openalex/authors.jsonl` (2 authors), retrieved from the API on 2026-11-12.

## Raw-zone layout (API retrieval)

- One JSON object per API response, stored one entity per line as JSON Lines, under
  `openalex/retrieved_on=<YYYY-MM-DD>/` in the raw bucket. Each batch is immutable; a
  refresh is a new batch.
- Every stored response has a locally computed SHA-256 and its retrieval timestamp.

## Abstracts (ruling 6)

- `abstract_inverted_index` is **retained in the raw zone** as returned by the API.
- Repository samples contain no abstracts: `abstract_inverted_index` is `null` in every
  committed work. `validate-manifest.sh` fails if any sample carries a non-null field whose
  name contains `abstract`.

## Work fields used

| Field | Type | Nullability | Notes |
|---|---|---|---|
| `id` | string URL `https://openalex.org/W<digits>` | required | Work ID. |
| `doi` | string URL `https://doi.org/<doi>` | nullable | Lowercased by OpenAlex. |
| `ids` | object | required | `openalex`, `doi`, and sometimes `mag`, `pmid`, `pmcid`. |
| `title` / `display_name` | string | nullable | Same value in the samples. |
| `publication_year` | integer | nullable | Can differ from dblp `year`. |
| `publication_date` | string `YYYY-MM-DD` | nullable | |
| `type` | string | required | For example `article`, `book-chapter`, `reference-entry`. |
| `authorships[]` | array | can be empty | Byline order. |
| `authorships[].author_position` | enum `first`, `middle`, `last` | required | |
| `authorships[].author.id` | string URL `https://openalex.org/A<digits>` | nullable | Null when OpenAlex has not assigned an author (sample: "M. Suriya" in W4211079928). |
| `authorships[].author.display_name` | string | required | |
| `authorships[].author.orcid` | string URL `https://orcid.org/<iD>` | nullable | |
| `authorships[].raw_author_name` | string | nullable | Name as printed in the source. |
| `authorships[].raw_orcid` | string | nullable | Added in the 2026-04-29 release. |
| `authorships[].institutions[]` | array | can be empty | `id`, `display_name`, `ror`, `country_code`, `type`. |
| `authorships[].raw_affiliation_strings` | array of string | can be empty | Free text. |
| `primary_location.source.display_name` | string | nullable | Venue name. |
| `topics[]`, `primary_topic` | object | nullable | Topic hierarchy. |
| `referenced_works[]` | array of work IDs | can be empty | |
| `updated_date` | timestamp string | required | |
| `abstract_inverted_index` | object | nullable | Retained in the raw zone (ruling 6). Set to null in the committed samples. |

## Author fields used

`id`, `orcid` (nullable), `display_name`, `display_name_alternatives[]`, `ids`
(`openalex`, `orcid`, `observed_orcids`), `affiliations[]` (institution plus years),
`last_known_institutions[]`, `works_count`, `cited_by_count`, `updated_date`.

## Identifier formats

- **OpenAlex IDs**: `https://openalex.org/` + entity letter (`W` work, `A` author, `I`
  institution, `S` source, `T` topic) + digits. Store the full URL; compare case-sensitively.
- **DOI**: `https://doi.org/` + lowercase DOI. Strip the prefix to join with dblp and Crossref.
- **ORCID**: `https://orcid.org/` + iD. Strip the prefix and verify the MOD 11-2 check digit.

## Known quirks (observed in the samples)

- Homoglyphs: `Beresford Ν. Parlett` contains U+039D GREEK CAPITAL LETTER NU, not Latin N.
- Trailing initial artefacts: `Jakub Kurzak A`, `Christof Vömel A`.
- OpenAlex attaches ORCID `0009-0005-2951-5256` to "Ming Gu", whom dblp disambiguates as
  `Ming Gu 0002`; agreement between the two is not guaranteed.
- `W2399495781` has DOI `10.1201/b16631-16` but title "Social and Environmental Issues",
  while dblp attaches that DOI to "Intelligent Energy-Aware Networks".
- Year differences with dblp (W4211079928: 2009 versus 2008).

## API shape (why no snapshot fields)

ScholarChain uses API records only. Documented differences from the snapshot
(help.openalex.org, last updated 2026-11-07), kept for reference: the API excludes XPAC works
by default (`is_xpac`), so XPAC works are not retrieved; `content_urls` and `is_traditional`
are API-only; `authors_count` and `locations[].provenance` are snapshot-only and therefore
absent; author `block_key` is API-only.

## Mapping to ScholarChain linkage keys

| ScholarChain linkage key | OpenAlex source |
|---|---|
| work source ID | `openalex:` + `id` |
| DOI | `doi` without the resolver prefix |
| researcher candidate ID | `authorships[].author.id` |
| ORCID | `authorships[].author.orcid`, `raw_orcid`, author `orcid` |
| normalized title | `title` |
| author sequence | `authorships[]` order, `raw_author_name` |
| year | `publication_year` |
| institution | `authorships[].institutions[].id` and `ror` |
| topic | `primary_topic.id` |
