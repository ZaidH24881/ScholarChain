# ORCID Public Data File: schema note

Owner: `dataset-engineer`. Manifest entry: `datasets.orcid` in `datasets/dataset-manifest.yaml`.
Schema note version: 1.2.0. Upstream: ORCID message model 3.0
(<https://github.com/ORCID/orcid-model/tree/master/src/main/resources/common_3.0>). Pinned file:
ORCID Public Data File 2026 (snapshot of public data as of 2026-10-13, figshare 34697766,
DOI 10.23640/07243.34697766.v1), CC0 1.0 with ORCID community norms
(<https://info.orcid.org/public-data-file-use-policy/>).

Samples: `datasets/samples/orcid/0000-0001-5045-1000.xml` and
`datasets/samples/orcid/0000-0001-5022-4000.xml`, tar members copied byte for byte from a
1 MiB range of `ORCID_2026_10_summaries.tar.gz`.

## File structure

- `ORCID_2026_10_summaries.tar.gz`: one XML record summary per iD, at
  `ORCID_2026_10_summaries/<last three characters of the iD>/<iD>.xml`. Each tar member is
  preceded by a PAX extended header. (The figshare description writes the path as
  `summaries/<NNN>/<iD>.xml`; the archive root is actually `ORCID_2026_10_summaries/`.)
- `ORCID_2026_10_activities_<check digit>.tar.gz` (11 files): full activity items per iD.
  **Out of scope** (human ruling 5, 2026-11-12): only the summaries file is used, and
  `fetch-orcid.sh` refuses to download activities archives.
- XML, UTF-8, root element `record:record` with many namespaces (`common`, `person`,
  `personal-details`, `activities`, `work`, `employment`, `education`, `email`, `address`).

## Fields used

| Field | XPath (namespaces abbreviated) | Type | Nullability | Notes |
|---|---|---|---|---|
| iD | `/record:record/common:orcid-identifier/common:path` | string | required | Also `common:uri` (`https://orcid.org/<iD>`). |
| claimed | `history:history/history:claimed` | boolean | required | |
| last modified | `history:history/common:last-modified-date` | timestamp | required | |
| given names | `person:person/person:name/personal-details:given-names` | string | optional | Can be absent when the name is private. |
| family name | `.../personal-details:family-name` | string | optional | |
| credit name | `.../personal-details:credit-name` | string | optional | |
| other names | `person:person/other-name:other-names/other-name:other-name/other-name:content` | list of string | can be empty | |
| works | `activities:activities-summary/activities:works/activities:group` | list | can be empty | One group per distinct work; a group can hold several sources. |
| work external ids | `.../common:external-ids/common:external-id` with `common:external-id-type`, `common:external-id-value`, `common:external-id-relationship` | list | can be empty | Use only `self` relationships of type `doi` for linkage. |
| work title | `.../work:work-summary/work:title/common:title` | string | optional | |
| employments, educations | `activities:employments/.../employment:employment-summary` | list | can be empty | `common:organization/common:name`, `common:organization/common:address` (institution city, region, country; kept, rulings-04 ruling 2), optional disambiguated organization id (ROR, GRID, Ringgold, FUNDREF), start and end dates. |
| email-verified flags | `history:history/history:verified-email`, `history:history/history:verified-primary-email` | boolean | present | **Dropped at ingestion** (rulings-04 ruling 3; see "Ingestion drops"). |
| emails | `person:person/email:emails/email:email` | list | usually empty | **Dropped at ingestion** (see "Ingestion drops"). |
| addresses | `person:person/address:addresses/address:address` | list | usually empty | **Dropped at ingestion** (see "Ingestion drops"). |

## Ingestion drops (approved 2026-11-12)

Human ruling 5 (`docs/agent-runs/phase-03/rulings-03.md`) approves dropping email and address
elements at ingestion. Human ruling 3 (`docs/agent-runs/phase-03/rulings-04.md`) adds the two
email-verified flags. The `hadoop-engineer` normalizer must remove these elements, with
all their descendants, before any record is parsed into a ScholarChain record or written
downstream. Namespace prefixes below are those declared on `record:record` in the 2026 file;
match on namespace URI and local name, not on the prefix.

| Element to drop | Namespace URI | Location | Contents | Ruling |
|---|---|---|---|---|
| `email:emails` | `http://www.orcid.org/ns/email` | child of `person:person` (`http://www.orcid.org/ns/person`) | container of `email:email` items (public email addresses, with source and visibility) | rulings-03, 5 |
| `email:email` | `http://www.orcid.org/ns/email` | inside `email:emails` | one email address; dropped with its container | rulings-03, 5 |
| `address:addresses` | `http://www.orcid.org/ns/address` | child of `person:person` | container of the person's own `address:address` items | rulings-03, 5 |
| `address:address` | `http://www.orcid.org/ns/address` | inside `address:addresses` | one address item; dropped with its container | rulings-03, 5 |
| `history:verified-email` | `http://www.orcid.org/ns/history` | child of `history:history` (`http://www.orcid.org/ns/history`) | boolean: whether an email was verified | rulings-04, 3 |
| `history:verified-primary-email` | `http://www.orcid.org/ns/history` | child of `history:history` | boolean: whether the primary email was verified | rulings-04, 3 |

The committed samples are byte-exact raw extracts with recorded SHA-256 values, so they still
contain these elements (empty `email:emails` and `address:addresses`, and both
`history:verified-*` flags with values `true` or `false`). The drop applies at ingestion,
not to the samples.

### Kept: institution location (rulings-04, ruling 2)

Ruling 5's "address" means the **person's own** address elements only: `address:addresses` and
`address:address` under `person:person`. It does not cover institution location.

- `common:organization/common:address` (`http://www.orcid.org/ns/common`), with
  `common:city`, `common:region`, and `common:country`, inside employment, education, and
  other affiliation summaries, is the institution's location (sample: Quito, Pichincha, EC).
  It is **kept** as affiliation evidence and must not be removed by the ingestion drop.

In both committed samples, `email:emails` and `address:addresses` are present as empty
elements with only a `path` attribute. In the bounded
1 MiB range, 12 of 352 complete summaries had `email:email` children. ScholarChain never uses
any of these for contact.

## Identifier formats

- **ORCID iD**: 16 characters, `NNNN-NNNN-NNNN-NNNC`. The last character is an ISO 7064
  MOD 11-2 check digit over the first 15 digits: `total = 0; for d in digits: total = (total + d) * 2;
  check = (12 - total % 11) % 11`, written as `X` when it equals 10. All iDs in the samples pass.
- **DOI in works**: values appear bare (`10.1387/ausart.24927`) or as URLs
  (`https://doi.org/10.1387/ausart.24927`), in any case. Normalize before joining.

## Known quirks (observed)

- 0000-0001-5045-1000 lists the same DOI in bare and URL forms.
- 0000-0001-5022-4000 has a name and nothing else.
- In the 1 MiB range, 12 of 352 complete summaries had public email elements; samples were
  chosen among records without them.
- The record for 0000-0002-4345-4200 (seen through the Public API, not committed) lists
  `10.1201/9781420011296.CH29` in uppercase, while Crossref and OpenAlex use lowercase.

## Mapping to ScholarChain linkage keys

| ScholarChain linkage key | ORCID source |
|---|---|
| researcher external ID | `orcid:` + iD (canonical when the checksum validates) |
| name evidence | given names, family name, credit name, other names |
| work evidence | normalized DOIs from `self` external ids of type `doi` |
| affiliation evidence | employment and education organization names and ids |
