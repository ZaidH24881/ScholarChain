# Crossref: schema note

Owner: `dataset-engineer`. Manifest entry: `datasets.crossref` in `datasets/dataset-manifest.yaml`.
Schema note version: 2.0.0. Upstream: Crossref REST API work message, `message-version` 1.0.0
(<https://www.crossref.org/documentation/retrieve-metadata/rest-api/>).

Access (human ruling 4, 2026-11-12, `docs/agent-runs/phase-03/rulings-03.md`): the public REST
API for subset DOIs only. No bulk download: the annual public data file is not used.

Licensing: bibliographic metadata, including references, are facts not subject to copyright;
Crossref-generated data is CC0; abstracts stay under publisher or author copyright
(<https://www.crossref.org/documentation/retrieve-metadata/>).

## Abstracts (ruling 6)

- Crossref abstracts are **excluded at ingestion**. The human-run `fetch-crossref.sh` deletes
  `message.abstract` before writing each response and deletes the unmodified download, so no
  abstract reaches the raw zone.
- Repository samples contain no abstracts. `validate-manifest.sh` fails if any sample carries
  a non-null field whose name contains `abstract`.

## Raw-zone layout

- One REST API response per DOI, abstract removed, under `crossref/retrieved_on=<YYYY-MM-DD>/`
  in the raw bucket, each with a locally computed SHA-256 and its retrieval date. Each batch is
  immutable; a refresh is a new batch.
- `fetch-crossref.sh` names each local file `works/doi-<escaped DOI>.json`. The bytes `a-z`,
  `0-9`, `.` and `-` stay; every other byte (uppercase letters, `/`, `:`, `%`, `_`, non-ASCII)
  becomes `%XX` with uppercase hex. The encoding is reversible, so different DOIs never share a
  file, also on case-insensitive file systems. The DOI is sent as one percent-encoded URL path
  segment (`/` as `%2F`) with curl `--globoff`, and is never word-split or globbed (Phase 11,
  B02b-3). Files written by earlier runs under the old `/`-and-`:`-to-`_` names are not reused.

Sample: `datasets/samples/crossref/works.jsonl` (4 records). Each line is the `message`
object of `GET https://api.crossref.org/works/{doi}`, without `abstract`.

## Fields used

| Field | Type | Nullability | Notes |
|---|---|---|---|
| `DOI` | string | required | Case-insensitive; Crossref returns lowercase in the samples. No resolver prefix. |
| `type` | string | required | For example `journal-article`, `book-chapter`, `other`. |
| `title[]` | array of string | can be empty | Usually one element. |
| `container-title[]` | array of string | can be empty | Series and book titles; can contain HTML entities (`&amp;`). |
| `issued.date-parts` | array of `[year, month?, day?]` | required in practice | Earliest publication date. |
| `published-print`, `published-online` | date-parts objects | optional | |
| `author[]` | array | optional, can be absent | Absent in 10.1201/b16631-16. |
| `author[].given`, `author[].family` | string | `given` optional | Organisational authors use `name`. |
| `author[].sequence` | enum `first`, `additional` | required per author | Byline order is the array order. |
| `author[].ORCID` | string URL `https://orcid.org/<iD>` | optional | Older deposits rarely have it. |
| `author[].authenticated-orcid` | boolean | optional | Crossref's flag for whether the iD is authenticated. Its exact deposit semantics were not re-verified in this phase. |
| `author[].affiliation[]` | array of objects with `name` | can be empty | Free text, sometimes with ROR ids. |
| `ISBN[]`, `ISSN[]` | array of string | optional | |
| `reference[]` | array | optional | References deposited by the member. |
| `license[]` | array | optional | Licence of the work content (not of the metadata). |
| `indexed.date-time` | ISO timestamp | required | When Crossref last indexed the record. Use as the change marker. |
| `abstract` | string (JATS XML) | optional | **Dropped at ingestion** (ruling 6). Never present in the raw zone or samples. |

## Identifier formats

- **DOI**: `10.<registrant>/<suffix>`; the suffix may contain any printable character. Compare
  case-insensitively after removing any `https://doi.org/` prefix.
- **ORCID**: `https://orcid.org/` + iD; verify the MOD 11-2 check digit after stripping.

## Known quirks (observed in the samples)

- `10.1201/b16631-16` has no `author` array and the title "Social and Environmental Issues";
  dblp links this DOI from a different chapter title.
- Transliteration differs from dblp: `Christof Voemel` (Crossref) versus `Christof V&ouml;mel` (dblp).
- `E Jason Riedy` without the period that dblp uses.
- Two records carried an `abstract` (JATS XML in a string); removed in the sample.
- 10.1387/ausart.24927 has an author ORCID with `authenticated-orcid: false`, so the iD is
  present but not flagged as authenticated.
- Each author also carries `role[]` (`{"vocabulary": "crossref", "role": "author"}`).
- Wiley reference-entry record `10.1002/9780470050118.ecse472` has `type` `other` and 194 references.

## Mapping to ScholarChain linkage keys

| ScholarChain linkage key | Crossref source |
|---|---|
| work source ID | `crossref:` + lowercase `DOI` |
| DOI | `DOI` |
| ORCID | `author[].ORCID` without prefix |
| normalized title | `title[0]`, HTML entities decoded |
| author sequence | `author[]` order with `sequence` |
| year | `issued.date-parts[0][0]` |
| venue | `container-title[]`, `ISSN[]`, `ISBN[]` |
