# Phase 03 — Licence verification (orchestrator, WebFetch, 2026-11-12)

Authority: human ruling 5 in `rulings-06.md`. Method: WebFetch of the licence, terms, and source URLs that `datasets/dataset-manifest.yaml` (v2.1.0) cites for each dataset, comparing the stated licence, access method, and restrictions with the manifest. Quotations are from the WebFetch extraction, a model summary of the page, not a raw byte copy. A reviewer may re-fetch any URL.

Verdict scale: VERIFIED, MISMATCH, or NO SOURCE CITED.

## Summary

| Dataset | Licence | Access method | Restrictions | Overall |
|---|---|---|---|---|
| dblp | VERIFIED | VERIFIED | VERIFIED | VERIFIED |
| OpenAlex | VERIFIED for the CC0 text; NO SOURCE CITED for "API data is CC0" | VERIFIED | VERIFIED | NO SOURCE CITED (API-scope licence claim) |
| ORCID | VERIFIED | VERIFIED | VERIFIED | VERIFIED |
| Crossref | VERIFIED | VERIFIED | VERIFIED | VERIFIED |

## dblp

**Licence: VERIFIED**
- Source: https://dblp.org/xml/README.txt (manifest `terms_url`).
- The page says the metadata "is released under the CC0 1.0 Public Domain Dedication license", and "all metadata is also released under Open Data Commons ODC-BY 1.0 license as a secondary license". It is dated "Version of November 22nd, 2019".
- The manifest says CC0-1.0 with ODC-BY 1.0 as a secondary licence, README version 2019-11-22. This matches.
- The page carries the heading "Legal Information". The manifest calls it README.txt, which is the URL's file name; the difference is cosmetic.

**Snapshot and access: VERIFIED**
- Source: https://drops.dagstuhl.de/entities/artifact/10.4230/dblp.xml.2026-11-01 (manifest `verification_url`).
- The page states the licence "Creative Commons Zero v1.0 Universal", publication date 2026-11-01, file `dblp-2026-11-01.xml.gz`, size 1.03 GB, and MD5 `18ad5db59592406ec74289975c4b44cb`.
- These match the manifest's pinned snapshot and its MD5. 1.03 GB is consistent with the manifest's 1,116,142,729 bytes.

**Restrictions: VERIFIED**
- The page imposes no use restrictions. A link back to dblp is requested, not required, and the data comes with no warranty.
- The manifest records none that the page contradicts.

## OpenAlex

**Licence text: VERIFIED**
- Source: https://openalex.s3.amazonaws.com/LICENSE.txt (manifest `text_url` and `verification_url`).
- The file is the "CC0 1.0 Universal" Creative Commons legal code.

**Licence scope ("OpenAlex data is CC0 whether read through the API or the snapshot"): NO SOURCE CITED**
- None of the cited pages states that API responses are CC0:
  - https://help.openalex.org/access/snapshot/ (the manifest's `terms_url`, last updated 2026-11-07) states no licence terms. It notes only that the bucket root "holds the license and release notes".
  - https://help.openalex.org/api/authentication/ makes no licence statement.
  - An extra check of https://help.openalex.org/ (not cited by the manifest) also has no licence statement.
- The CC0 file sits in the snapshot bucket. Ruling 3 makes the API the only access path, so the claim that matters is the one with no official source cited.
- Action: dataset-engineer should cite an official OpenAlex page that states the licence of API data, or mark the API licence scope as unverified. This is an open item, not evidence of a different licence.

**Access method: VERIFIED**
- Source: https://help.openalex.org/api/authentication/ (last updated 2026-11-03).
- The key can be sent "as a bearer token in the `Authorization` header" or as an `api_key` query parameter. A free key "raises your daily budget 10×", and a free account's budget is "$1 a day".
- The manifest says a Bearer header, $1 a day, and 10× over keyless use. This matches.
- The manifest's keyless figure of $0.1 comes from response headers, as the manifest itself says. The page gives no keyless dollar amount, and $0.1 is consistent with "10×".

**Restrictions: VERIFIED.** No licence restriction is stated, apart from the metered budget, which the manifest records.

## ORCID

**Licence: VERIFIED**
- Sources:
  - https://info.orcid.org/public-data-file-use-policy/ (manifest `terms_url`).
  - https://api.figshare.com/v2/articles/34697766 (manifest `verification_url`).
- The policy page says the file is released under "a Creative Commons CC0 1.0 Universal public domain dedication". It also says "the underlying data elements remain subject to any rights of the individuals featured", which covers privacy and publicity.
- Its community norms: attribute ORCID as the source; "Do not modify any data so as to make it false, incomplete, defamatory, or misleading"; and "Respect the rights of privacy and publicity of the individuals featured".
- The figshare record shows licence "CC0", title "ORCID Public Data File 2026", published 2026-10-22T08:03:59Z.
- All of this matches the manifest's licence notes.

**Access method and snapshot: VERIFIED**
- Figshare lists `ORCID_2026_10_summaries.tar.gz` at 57,290,954,546 bytes with MD5 `a55a16fe0b292bda03cc6016546c8984`. This matches the manifest and the summaries-only scope (ruling 5). The eleven activities archives are listed by figshare and are excluded by the manifest.

**Restrictions: VERIFIED**
- The privacy carve-out and community norms are recorded in the manifest.
- Dropping email, personal address, and the email-verified flags is a project policy (rulings 03-r5 and 04-r3). It is stricter than the source requires and is consistent with "respect the rights of privacy".

## Crossref

**Licence: VERIFIED**
- Source: https://www.crossref.org/documentation/retrieve-metadata/ (manifest `text_url` and `verification_url`).
- The licensing table lists bibliographic metadata as "Facts, not subject to copyright", and gives CC0 for Crossref-generated data, the Open Funder Registry, and the Retraction Watch database.
- For abstracts it lists "Copyright held by publisher or author". The text adds that members "retain the license under which they were published".
- This matches the manifest's licence summary, including that abstracts remain under publisher or author copyright.

**Access method: VERIFIED**
- Source: https://www.crossref.org/documentation/retrieve-metadata/rest-api/ (manifest `terms_url` and `landing_url`).
- The page says "No sign-up is required to use the REST API". This matches the manifest (REST API only, no key).
- The page also points to a "polite pool" through a `mailto` parameter. The reviewer should confirm that `fetch-crossref.sh` does not embed a personal email address. Any contact address must come from human-supplied configuration.

**Restrictions (abstracts): VERIFIED**
- The page says: "Some abstracts contained in the metadata may be subject to copyright by publishers or authors."
- The manifest excludes Crossref abstracts at ingestion and from samples (ruling 6). This is consistent with the source.
- The website's own content is CC BY 4.0. That covers the documentation, not the metadata, and does not affect the manifest.

## Open items
1. OpenAlex: no official source is cited for the CC0 status of API data, which is now the only access path. Owner: dataset-engineer. The human may waive this or route it.
2. Crossref polite-pool `mailto`: the reviewer should confirm that no personal contact address is hard-coded in a script.
