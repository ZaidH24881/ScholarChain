# dblp XML: schema note

Owner: `dataset-engineer`. Manifest entry: `datasets.dblp` in `datasets/dataset-manifest.yaml`.
Schema note version: 1.1.0. Upstream schema: dblp DTD release 2023-06-28
(<https://doi.org/10.4230/dblp.xml.dtd.2023-06-28>, CC0), referenced by the pinned snapshot
`dblp-2026-11-01.xml.gz` as `<!DOCTYPE dblp SYSTEM "dblp-2023-06-28.dtd">`.

Samples: `datasets/samples/dblp/dblp-2026-11-01-excerpt.xml` (real, CC0),
`datasets/samples/dblp/dblp-synthetic-types.xml` (synthetic), and the DTD itself.
Bounded local slices (outside the repository) are described in `datasets/schemas/dblp-slice.md`.

## File structure

- One XML document, encoding `ISO-8859-1`, root element `dblp`.
- Non-ASCII characters are written as character entities defined in the DTD (for example
  `&ouml;`, `&eacute;`). A parser must load the DTD, or the entities will not resolve.
- Records are direct children of `dblp`. Record elements: `article`, `inproceedings`,
  `proceedings`, `book`, `incollection`, `phdthesis`, `mastersthesis`, `www`, `person`, `data`.
- In the dump, consecutive records are not separated by whitespace (`</incollection><incollection ...>`).
- The dump begins with reference works (`reference/...` keys). The first 4 MiB of the
  compressed 2026-11-01 snapshot contained only `incollection`, `book`, `proceedings`,
  and `mastersthesis` records.

## Fields used by ScholarChain

| Field | XML location | Type | Nullability | Notes |
|---|---|---|---|---|
| record type | element name | enum (see above) | required | `www` records with title `Home Page` are person records, not works. |
| dblp key | `@key` | string | required, unique | Slash-separated, for example `conf/sigmod/Name21`. Stable across snapshots except for rare merges. |
| mdate | `@mdate` | date `YYYY-MM-DD` | required | Last modification of the record. Used for change detection between snapshots. |
| publtype | `@publtype` | string | optional | For example `encyclopedia`, `informal`, `withdrawn`. |
| authors | `author` elements, in order | list of string | zero or more | Byline order is the element order. Can be empty (encyclopedia entries). |
| author ORCID | `author/@orcid` | string `NNNN-NNNN-NNNN-NNNX` | optional | Bare iD, no URL prefix. |
| editors | `editor` elements | list of string | zero or more | Proceedings and books. Not coauthors. |
| title | `title` | mixed content string | required in practice | Ends with a period. Can contain markup such as `sub`, `sup`, `i`. |
| year | `year` | integer | optional per DTD, present in practice | Publication year as dblp records it. |
| venue | `journal` (articles) or `booktitle` (proceedings, chapters) | string | optional | Abbreviated venue name. |
| proceedings link | `crossref` | dblp key | optional | Key of the parent `proceedings` or `book` record. |
| electronic editions | `ee` elements | list of URL | zero or more | DOIs appear here, usually as `https://doi.org/...`. |
| volume, number, pages | `volume`, `number`, `pages` | string | optional | Strings, not integers (`pages` can be `159` or `815-819`). |
| url | `url` | dblp-relative path | optional | Table-of-contents location on dblp.org. |

## Identifier formats

- **dblp key**: `@key`, a slash-separated path. Treat as an opaque string. Namespaced work ID
  `dblp:<key>`.
- **dblp person name with homonym number**: a trailing four-digit number separated by a space
  (`Ming Gu 0002`, `Manish Singh 0001`) disambiguates people with the same name. Keep the
  number as part of the dblp person identity; strip it only for name-similarity features.
- **DOI**: extracted from `ee` values. Accept `https://doi.org/<doi>` and `http://dx.doi.org/<doi>`.
  A DOI embedded in a publisher URL (sample: `http://www.crcnetbase.com/doi/abs/10.1201/b16631-16`)
  is a weaker signal and must be marked as URL-derived. Normalize to lowercase without the
  resolver prefix. DOIs start with `10.` and contain a `/`.
- **ORCID**: `author/@orcid`. 16 characters in four hyphen-separated groups; the last character
  is an ISO 7064 MOD 11-2 check digit (`0`-`9` or `X`). Reject values whose check digit fails
  (the synthetic sample carries `0000-0002-1825-0098`, which fails on purpose).

## Known quirks (observed in the samples)

- `reference/vision/X14bd` has no author.
- `reference/crc/HidaDLKGBTLLMVLRDKPB07` has 17 authors, one entity-encoded name
  (`Christof V&ouml;mel`), one homonym number, and one ORCID attribute.
- `reference/wiley/GurerLBDHCCGMPWSSCTG08` says 2008; Crossref and OpenAlex say 2009.
- `reference/crc/AudzevichMRSTCAHWWPWDEE12`: the DOI inside its `ee` resolves to a chapter
  with a different title in Crossref and OpenAlex.
- Some record types (`incollection` in encyclopedias) have `publtype="encyclopedia"`.

## Mapping to ScholarChain linkage keys

| ScholarChain linkage key | dblp source |
|---|---|
| work source ID | `dblp:` + `@key` |
| DOI | normalized DOI from `ee` (flag URL-derived ones) |
| ORCID | `author/@orcid` |
| normalized title | `title` text, markup removed, case-folded, trailing period removed |
| normalized author sequence | `author` texts in order, homonym number kept separately |
| year | `year` |
| venue | `journal` or `booktitle`, plus `crossref` key |

## Approved subsets

Approved by the human on 2026-11-12 (`docs/agent-runs/phase-03/rulings-03.md`, ruling 2).
Recorded under `datasets.dblp.subsets` in the manifest. Filter parameters come from
configuration, never from code literals.

| Subset | Record types | Key prefix | Years | Count |
|---|---|---|---|---|
| smoke | `article`, `inproceedings` | `journals/pvldb/` or `conf/sigmod/` | all | unknown until a full snapshot is measured |
| functional | `article`, `inproceedings` | any | 2015 to 2024 inclusive | unknown until a full snapshot is measured |
| scale | all | any | all | not applicable |

Normalization functions and match policy are owned by `hadoop-engineer` and
`entity-resolution-engineer`; this note only records what the source contains.
