# ScholarChain release manifest

Rendering of `release-manifest.json` (schema_version 1), written by `scripts/release-manifest.sh` from committed files. Values that a source record does not hold are shown as NOT RECORDED.

- Commit: `8d45604bf98a54a244a7448f186d3aa63d4d4a18`
- Generated (UTC): 2026-11-30T06:50:42Z
- Environment: dev, account 653749717498, Region us-east-2 (source: `releases/deployments/dev-20261124T095237Z-8ba39db96a7c.json`)

## Test counts (final clean-clone check)

| check log | sha256 | total | passed | failed | errors | skipped | ignored | canceled | pending | summary lines |
|---|---|---|---|---|---|---|---|---|---|---|
| docs/agent-runs/phase-17/c1-clean-check.txt | 9aa993999af231a36faa43d1eaac3496466afe8472c9d27ef503b371016f05a0 | 1991 | 1990 | 0 | 0 | 1 | 0 | 0 | 0 | 9 |

## Deployments (final: 03)

| deploy | record | source commit | image tag | pushed digest | running digest | plan sha256 | normalized digest | approval record | approval sha256 | approval matches plan |
|---|---|---|---|---|---|---|---|---|---|---|
| 01 | releases/deployments/dev-20261124T025700Z-1bcef4f79814.json | 1bcef4f798140df4b015bc344a7740c4dc831030 | 1bcef4f798140df4b015bc344a7740c4dc831030 | sha256:4c99116d76e72c652979f1504a7121e79817dbf4d9ecde4c558dd61cd98fafd9 | sha256:4c99116d76e72c652979f1504a7121e79817dbf4d9ecde4c558dd61cd98fafd9 | c47ecbfe7f5bc084775b4bfcafd8162c11d1b085525441f93a6d3a12c92f1db7 | 3642fbc7acb3b3ee378c6109a91a3d130fcd36c98ba72b7352a6c5e7c89770bd | releases/approvals/dev-c47ecbfe7f5b.md | c7cd5764746c02f47c877c62df4778c003896bab0a73931f7c4150164934a6c9 | true |
| 02 | releases/deployments/dev-20261124T080114Z-28185d37c89b.json | 28185d37c89b2edddd841763ee81da018bd54a28 | 28185d37c89b2edddd841763ee81da018bd54a28 | sha256:dbf32b7e60c8282f912e436756211dec367d30f29a3f8fd0d6c8a58cfaa82f92 | sha256:dbf32b7e60c8282f912e436756211dec367d30f29a3f8fd0d6c8a58cfaa82f92 | e11587beb4a5a37b7521628a9ffab5714a525264b782b09e42b62c487d1fdf67 | 191f44dbd9e2e2ea79e2d7ab766a65a2751d436ca8d05a4bc0d15270dead8f4d | releases/approvals/dev-e11587beb4a5.md | ba4a5e48887b47b81e49325f59a4cb3376c7dbaf72699cbccf90b1ad98121252 | true |
| 03 | releases/deployments/dev-20261124T095237Z-8ba39db96a7c.json | 8ba39db96a7cf332e5bd5da6ef9745744d319499 | 8ba39db96a7cf332e5bd5da6ef9745744d319499 | sha256:57c44467413c738f4b384a6a2fa4d1fb01cf65dda900e02085798b8fe78e9d01 | sha256:57c44467413c738f4b384a6a2fa4d1fb01cf65dda900e02085798b8fe78e9d01 | 34bf89342946c8fbb8da3ccb5d271f53e41aa961d21cd5f3d5821c3f08a755ab | ba9b201e78b633d35bf9fce7cb53d07a7ec78acdfd94ae8b6965b53c14e9e7d3 | releases/approvals/dev-34bf89342946.md | 0e5530ca18f670d1c45c0b65f947e4a1b2300574449baebca5b5d52337e9dedc | true |

Per-service running digests of the final deployment:

| service | image tag | running digest | task definition revision |
|---|---|---|---|
| scholarchain-dev-evidence | 8ba39db96a7cf332e5bd5da6ef9745744d319499 | sha256:57c44467413c738f4b384a6a2fa4d1fb01cf65dda900e02085798b8fe78e9d01 | 3 |
| scholarchain-dev-graph | 8ba39db96a7cf332e5bd5da6ef9745744d319499 | sha256:57c44467413c738f4b384a6a2fa4d1fb01cf65dda900e02085798b8fe78e9d01 | 3 |
| scholarchain-dev-query | 8ba39db96a7cf332e5bd5da6ef9745744d319499 | sha256:57c44467413c738f4b384a6a2fa4d1fb01cf65dda900e02085798b8fe78e9d01 | 8 |

### Deployment history

| record | sha256 | kind | source commit | pushed digest | plan sha256 | approval record |
|---|---|---|---|---|---|---|
| releases/deployments/dev-20261123T011049Z-9db297c21f67.json | 8f0f770c60130cfcecb18b85f413a6bb8f44f496318d67c6d32d7285d500b885 | bootstrap-ecr | 9db297c21f67016ca607793905fc491c5515d699 | sha256:1d0af102969beeb333ef90ff7ca6747dfa13f70b138fba6526b3f2a2e1f63c7f | 15ebb395dee9de6f70906719d032ef29d9766e5943c9698574a673fefe0ae45a | releases/approvals/dev-15ebb395dee9.md |
| releases/deployments/dev-20261123T051341Z-633efd9d4b1e.json | ef992a413ef72fa9b31fc10800e80519c7a4a5882a12932a4640267ddf46e99c | deploy | 633efd9d4b1ebd0bec7223a785a6082e40d07392 | sha256:99ea83569dfc15ffcbf3cfbd72043e300f1260cc585bd9fc032196a8692b5bc2 | cdf8704e5615fc60a0322df790904ffa451408531fe7ec2a3cb4c00591e12988 | releases/approvals/dev-cdf8704e5615.md |
| releases/deployments/dev-20261123T063123Z-76ed36e785f9.json | c1688473f5e650b0a696bcc7c2f88c039b11d56edc0241d4ff2653e569e6b8cb | deploy | 76ed36e785f94f276a5e0e201f035d1d429b90bc | sha256:fd7c5e39848b5d16656cf2df1cc3c94788d0ad6f311b909df8a0650f6ece862d | c23dc8164cbd782aa4d3880571537bea278b17a49b773839e697ec256abb5121 | releases/approvals/dev-c23dc8164cbd.md |
| releases/deployments/dev-20261123T090555Z-f159038ac0d1.json | b9fe80e51c0ea31e3daa57f1129c4d045abcc5ff432a617b314111544306a690 | deploy | f159038ac0d18570b83b1dd23da1d3289c827b0a | sha256:7f6053df9c0c26dddba87220c4fba128592d5cd52d0679ebf0eb513ff28c3732 | d345c92675da9f2aaa9a0e02a4ff14895d1f50880783c2ca202c5d571c6fed56 | releases/approvals/dev-d345c92675da.md |

## Approval records

| record | kind | sha256 |
|---|---|---|
| releases/approvals/dev-15ebb395dee9.md | plan | 66ad3b19e16b988b9851499ef6eac59715199b73827e933e092ab24cba7d0374 |
| releases/approvals/dev-348afc237ffd.md | plan | cdd933b4286addbdd4ee2b1308fc090e9cac543862b1015ce00ee4caca00a4bd |
| releases/approvals/dev-34bf89342946.md | plan | 0e5530ca18f670d1c45c0b65f947e4a1b2300574449baebca5b5d52337e9dedc |
| releases/approvals/dev-3ae45c822e89.md | plan | ca5a1669241dbb512c7d6cb57397d7bb6a3b145342a1e702f37ba68eedfbc2b8 |
| releases/approvals/dev-c23dc8164cbd.md | plan | fe8f78f61fd89f2e0215f27df214b66784932b695cc35c6480702c0f46d30d4e |
| releases/approvals/dev-c47ecbfe7f5b.md | plan | c7cd5764746c02f47c877c62df4778c003896bab0a73931f7c4150164934a6c9 |
| releases/approvals/dev-cdf8704e5615.md | plan | d27536ca440de56efc7a7b1f07d8a27973b27ce8f49bbee0fb47ae56c0880df1 |
| releases/approvals/dev-d345c92675da.md | plan | 4f20c6d806bca15902949adfaa457f000791e32159e6d6163ac0f994743532ea |
| releases/approvals/dev-e11587beb4a5.md | plan | ba4a5e48887b47b81e49325f59a4cb3376c7dbaf72699cbccf90b1ad98121252 |
| releases/approvals/dev-experiment-d-query-load.md | experiment | 7b70bd9a542c60ec63a4af2de5902c3209b5a5355f13a7bc51783f94ee0f791c |
| releases/approvals/dev-experiment-e-retrieval-modes.md | experiment | 6072a04ac331fefd41977c953ae5b0863267aa82f6fc3d64be1b04e132ba2357 |
| releases/approvals/dev-experiment-f-failure-recovery.md | experiment | 465be638cac84ddf4bb5ea19b8f349e997259670852d5a8a9aeb5d9bcf18771d |
| releases/approvals/dev-load-run-038f46c4fec96549c8eff2ff2e90d2d7.md | load | a9deac9929459ce417a0ca911a2c9f00764e82618b3bb5d78ff283fe4d2ec2ee |
| releases/approvals/dev-pipeline-exp-a-hadoop-001.md | pipeline | 736e2ee859d01eee1c2486089d55ea3aca47750b1c57e33f3f7aca0d35e4755e |
| releases/approvals/dev-pipeline-exp-a-hadoop-002.md | pipeline | 1a298ad62097a5f21bc1304a75583a03085e9e14afd4632e726240d1cb982268 |
| releases/approvals/dev-pipeline-exp-a-spark-001.md | pipeline | f678ac90d0f7cab59bf5d13ba163489616afd30e1108b1917d2559815ffce6b5 |

## Dataset snapshots

Manifest `datasets/dataset-manifest.yaml` version 2.2.0, sha256 `6ddbe91bb8eb940648eae573d6ca2116cdbcb3d65573660e418c2eaf4377fe35`.

| source | name | snapshot date | sha256 | published checksum | algorithm | samples |
|---|---|---|---|---|---|---|
| crossref | Crossref metadata (REST API) | unknown | NOT RECORDED | unknown | NOT RECORDED | datasets/samples/crossref/works.jsonl cbd26b8c91f97d53233ddc6fd75f0e8d911528e84f1beb7b6d1ba8979e6cfcfb |
| dblp | dblp computer science bibliography (XML dump) | 2026-11-01 | NOT RECORDED | 18ad5db59592406ec74289975c4b44cb | md5 | datasets/samples/dblp/dblp-2023-06-28.dtd 03ec35cb34a4227572a0e89da407b06b6e44a6cc23e19cabc3b49b702a5f897d; datasets/samples/dblp/dblp-2026-11-01-excerpt.xml 0ceece561ab7165ed242821f2de519c1e6eaaf7ed6f0518a74de3282cb53428c; datasets/samples/dblp/dblp-synthetic-types.xml fa12eb1f20f99a041b1084b70b8524146ff6fbb1e9e17954da793f1ff86251d1 |
| openalex | OpenAlex | unknown | NOT RECORDED | unknown | NOT RECORDED | datasets/samples/openalex/authors.jsonl c1dd9a91861d6721ed2506108049dd1483719173488a0717b09ca8ecf8a89b97; datasets/samples/openalex/works.jsonl 22c760b2c5db9efd613d9dc0116f2a73785cf7aa9b13d7725f9e3a46cc13c24e |
| orcid | ORCID Public Data File | 2026-10-13 | NOT RECORDED | a55a16fe0b292bda03cc6016546c8984 | md5 | datasets/samples/orcid/0000-0001-5022-4000.xml 1f025412b9539ea84119e131c3c1129c086ca719467f2818f38ed07aaccd76f2; datasets/samples/orcid/0000-0001-5045-1000.xml 77aa2f7eb8dfd89efeccc8ba4888aa000879fef355facb437dd2da41f252a2a2 |

## Run IDs

Load run: `run-038f46c4fec96549c8eff2ff2e90d2d7`.

| load record | run id | status | start | end | stores |
|---|---|---|---|---|---|
| releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.attempt-20261124T033502Z.json | run-038f46c4fec96549c8eff2ff2e90d2d7 | FAILED | 2026-11-24T03:35:02Z | 2026-11-24T04:24:07Z | dynamodb COMPLETE 184161/184161; neptune COMPLETE 129068/129068; s3-vectors FAILED 0/6039 |
| releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.json | run-038f46c4fec96549c8eff2ff2e90d2d7 | COMPLETE | 2026-11-24T08:05:11Z | 2026-11-24T08:17:09Z | dynamodb COMPLETE 184161/184161; neptune COMPLETE 129068/129068; s3-vectors COMPLETE 6039/6039 |
| releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.upload-20261124T030516Z.json | run-038f46c4fec96549c8eff2ff2e90d2d7 | UPLOADED | 2026-11-24T03:05:16Z | 2026-11-24T03:32:05Z |  |
| releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.verify-20261124T081823Z.json | run-038f46c4fec96549c8eff2ff2e90d2d7 | VERIFIED | 2026-11-24T08:18:23Z | 2026-11-24T08:19:58Z |  |
| releases/load-runs/dev-run-038f46c4fec96549c8eff2ff2e90d2d7.verify-20261124T082112Z.json | run-038f46c4fec96549c8eff2ff2e90d2d7 | VERIFIED | 2026-11-24T08:21:12Z | 2026-11-24T08:22:27Z |  |

| pipeline record | stage | run | status | git sha | dataset snapshot |
|---|---|---|---|---|---|
| releases/pipeline-runs/dev-exp-a-hadoop-001.json | hadoop | {"cluster_id":"j-0357223HXCSFXNR9LF4","cluster_may_be_running":false,"cluster_name":"scholarchain-dev-bounded-hadoop-exp-a-hadoop-001","cluster_state":"TERMINATED_WITH_ERRORS","label":"exp-a-hadoop-001","run_id":null,"run_id_from":"none","run_id_source":"derived","step_id":"s-081066214GTEHII08AGR","step_state":"CANCELLED","timed_out":false} | failed | c68c443e30dc71f60d3e7ee09d6e48769f93e7b5 | {"crossref":"2026-11-12","dblp":"2026-11-01","openalex":"2026-11-12","orcid":"2026-10-13","tag":"crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13"} |
| releases/pipeline-runs/dev-exp-a-hadoop-002.json | hadoop | {"cluster_id":"j-00669301O8IPXHD4P6OM","cluster_may_be_running":false,"cluster_name":"scholarchain-dev-bounded-hadoop-exp-a-hadoop-002","cluster_state":"TERMINATED","label":"exp-a-hadoop-002","run_id":"run-0a8c9d7d27edc29d44b2ac28e6a78691","run_id_from":"index","run_id_source":"derived","step_id":"s-01547751A8CBFMFF39WV","step_state":"COMPLETED","timed_out":false} | proven | 87057e6e57eb3160c123e1640aba206c42ccbcf9 | {"crossref":"2026-11-12","dblp":"2026-11-01","openalex":"2026-11-12","orcid":"2026-10-13","tag":"crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13"} |
| releases/pipeline-runs/dev-exp-a-spark-001.json | spark | {"cluster_id":"j-04566492Z5B95SQSMUF2","cluster_may_be_running":false,"cluster_name":"scholarchain-dev-bounded-spark-exp-a-spark-001","cluster_state":"TERMINATED","label":"exp-a-spark-001","run_id":"run-385436a37a11a715761d802b20c3f01d","run_id_from":"output-prefix","run_id_source":"derived","step_id":"s-063006029LUTJE7LW1LE","step_state":"COMPLETED","timed_out":false} | proven | 11b981238acfaaddd96725a4a2d1a1e41818e2ba | {"crossref":"2026-11-12","dblp":"2026-11-01","openalex":"2026-11-12","orcid":"2026-10-13","tag":"crossref-2026-11-12_dblp-2026-11-01_openalex-2026-11-12_orcid-2026-10-13"} |

## Prompt and schema versions

| file | version field | name version | sha256 |
|---|---|---|---|
| prompts/benchmark/collab-benchmark-spec-v1.json | NOT RECORDED | v1 | bf26b04a2f81b8d585ebfe6ddc8b34dd4808a73d6d60e78a6f5e30fb25acbcd4 |
| prompts/benchmark/collab-benchmark-spec-v1.md | NOT RECORDED | v1 | 158c696da8d5435b0d4f11b6c78ea670f5b829eaa0cec1d0d9f846366b20df27 |
| prompts/benchmark/collab-benchmark-spec-v2.json | NOT RECORDED | v2 | f8eed2ecde1fe030a9e8e415dac22c05bc2e8f99dcef01a2c8c323e8d32eb5d8 |
| prompts/benchmark/collab-benchmark-spec-v2.md | NOT RECORDED | v2 | 8bc62e7ccbaaa9b68677b505d8eb0279c338056fc843d3db254b3bfef271b12f |
| prompts/benchmark/collab-benchmark-v1.json | NOT RECORDED | v1 | 6b1230050f441a2239cbf579469bb35ee9be2034c8078a77b4042ce051deb1cd |
| prompts/benchmark/collab-benchmark-v2.json | NOT RECORDED | v2 | 54f72d72769278c036836d5c10b5a72117ecacc21e82972d5b429bb3a20fa523 |
| prompts/chunking/chunking-policy-v1.md | NOT RECORDED | v1 | 123278f035c648aed45ab72092e6ff4b2879590016ac84f65400e00b2f078fef |
| prompts/embedding/embedding-model-spec-v1.md | NOT RECORDED | v1 | d1c88f58720a2b0f23cbe29c9d78b932c4aeb053123b9c5aac195d1f1e491a89 |
| prompts/runtime/answer-synthesis-v1.md | NOT RECORDED | v1 | 16ce969a47b5d752c6e114344ba85a7d34a8f0a9a00ca7617afd45457e25b292 |
| prompts/runtime/answer-synthesis-v2.md | NOT RECORDED | v2 | 898ce154107e2374520e2570e5bd14f96e12342df1a50fadedb9f37d12642fa2 |
| prompts/runtime/answer-synthesis-v3.md | NOT RECORDED | v3 | d1748be8d4c77832a4e655ac82ab85bc3c231705514a970887ecd6bb008427c8 |
| prompts/runtime/answer-synthesis-v4.md | NOT RECORDED | v4 | edbf65a12d47a5dd6454d51fc0825ee73c649c58cc76d128e7a4be955d6cd39f |
| prompts/runtime/query-planner-v1.md | NOT RECORDED | v1 | 353c2c707443c7e4b9d3f0e9892934fecd9c4a047375da8e577ce5735169b60e |
| prompts/schemas/answer-synthesis-output-v1.json | scholarchain/answer-synthesis-output-v1 | v1 | a5b6d6297bf6ed383b8a5dd770e2633dc7939273789e267ce05abb8f5036cbff |
| prompts/schemas/answer-synthesis-output-v2.json | scholarchain/answer-synthesis-output-v2 | v2 | 8a4ea28b2dfc9501cbad175962730fb2605e1d9609611891b357a3afe1adec79 |
| prompts/schemas/query-audit-v1.json | scholarchain/query-audit-v1 | v1 | ac610b3a76e13cfe0f89900117c913f052cba69ef6e957e0445ce0674930f384 |
| prompts/schemas/query-plan-output-v1.json | scholarchain/query-plan-output-v1 | v1 | 54197eeec4795e2b57cf362862936262d0dcbf8e0c13eba4916ee83c539d68b8 |
| prompts/schemas/semantic-context-block-v1.json | scholarchain/semantic-context-block-v1 | v1 | 2a1258db083b61aab90b6613c2a5d2610b09b2cc997b38cdcb6dd80b7417ebaa |
| prompts/schemas/semantic-context-block-v1.md | NOT RECORDED | v1 | f550274548d953733bb0d48515fe6a0aa5c33ee577a7cec4129593d6fb3b8c8f |
| prompts/smoke/retrieval-smoke-spec-v1.json | NOT RECORDED | v1 | 354fa3a6109860285e622ef370fc9a66d203167e9efe43d41ca1d7cac8cd5b17 |
| prompts/smoke/retrieval-smoke-spec-v1.md | NOT RECORDED | v1 | 384fdbc6d9b8460b658eb260ff1d5483018ee74a2be640ee10fdb00eb6bf6cad |
| prompts/templates/semantic-templates-v1.json | NOT RECORDED | v1 | 9ac60b9645dd89f073af17a39107042aaba5240516f0c81c8eb6f572868a29c0 |
| prompts/templates/semantic-templates-v1.md | NOT RECORDED | v1 | f06e65ff4a5d241eb50975c33aec000818df0591a9dca8fd434a703286c082d6 |

## Models

| item | value | sources |
|---|---|---|
| embedding_model_id | voyage-4-lite | infra/terraform/variables.tf (variable embedding_model_id default); modules/rag/src/main/resources/scholarchain-rag.conf (model-id); prompts/embedding/embedding-model-spec-v1.md |
| embedding_model_version | ems1-8904872500bf63ee | infra/terraform/environments/dev.tfvars (embedding_model_version) |
| synthesis_model_id | claude-haiku-5-5 | infra/terraform/variables.tf (variable synthesis_model_id default); modules/rag/src/main/resources/scholarchain-rag.conf (model-id) |
| verification_model_id | claude-haiku-5-5 | infra/terraform/variables.tf (variable verification_model_id default) |

## Evidence directories

| directory | SHA256SUMS sha256 | entries | verifies |
|---|---|---|---|
| evidence/20261122T005935Z-7fcb210ff858 | d7d337d4748bbbd8c5dc098d2c9071ffffc27390e198c150914ea6e9655b141c | 153 | true |
| evidence/20261123T092545Z-5302d996b9b0 | b3dbd2dd4773cbb32415601f91b4dc985b8d37a8f693f8e5e0a30df0bf54ff35 | 319 | true |
| evidence/20261124T210242Z-582e1623fb6a | cf5a62946ef53ac8a1157b7cfdd96f5e0b4bea1992663361534e7c56b3bd86c6 | 331 | true |

## Terraform plan summary

`docs/agent-runs/phase-17/plan-summary-04.txt` (sha256 `edba0ff20a96655d35fd376b76d06fcf061f24471d60fbd07a6598f903b637fc`): plan sha256 652908f600234e43d1dac578904175fd3bd271643b913ecf366f9a98e68bf802, normalized digest 1ceb2a5ea2d207b255ef2fb0ae129748cd930e5b0816c6bab29254207f995b17, counts add=0 change=0 destroy=0.

## Documents

| file | class | sha256 |
|---|---|---|
| .claude/settings.json | constitutional | 70a0f05aeb52c1f70b993d1aadf350125227fe9765a97630bdc9ceab46bbfa67 |
| .mcp.json | constitutional | 6c89c30fd92c588fe32ba2351da6e44666dd088564ac076baa9a7a3f34307ca8 |
| CLAUDE.md | constitutional | 5c1e06a3e7b7e80f8b023f2e22973ebbd9f5f1e9ccb2a952e0a1147fbb0fc31d |
| README.md | deliverable | 708276973cda227cea5c261b1ec82352523347b480bc9844dd2c997acf8cd382 |
| docs/agents.md | constitutional | 422015ecd3f0e6189550f20caaf3b8dcdedec008eab162714aa3005362153cf1 |
| docs/api.md | deliverable | ebd641c87840de6f3721dc9b88f0af08ac266992b82d16d6cb8cdf4e5336461b |
| docs/architecture.md | deliverable | ad77bb0f52d8a9eee5a9864f8b29129d3e86fc519fa4cec22dbd9962e0c182f0 |
| docs/data-lineage.md | deliverable | 10c13d03ae71d4c3686d6f216553f7fca7a9ee26951e06a19df0c612f5ea7941 |
| docs/deliverables.md | deliverable | 13726df92590006587c31fef0c7f3714e6fe4bbd917951a09c75104660f0c706 |
| docs/demo-script.md | deliverable | a445d900f119de7c3c51cf324ad8c9f05fe8dfd122009bc4804a50cf59f1947f |
| docs/evaluation.md | deliverable | f49b78b5c4222f1071a65c9a0355d503e48454f272c98bc00e93fecf95519182 |
| docs/reproduce.md | deliverable | 17b8d1ecc9e6eb79d8c080fa1d10e785dda86947edb229ef06c4ffe65c091140 |
| docs/runbook.md | deliverable | f247a36cc7648bca55f963416a86c2be1e489850562b3a932f277ca0dd401306 |
| docs/service-limits.md | deliverable | 4b795367e204f03bc13510cfe7d4ec8a5a386a44074f0621f19e6f7fd2735836 |
| docs/threat-model.md | deliverable | 24c542f28084c072caff75204e7e86dd4e363a445a0429e4f2d0d6987f0c458b |
| docs/versions.md | deliverable | b8e3bbe21cf673128e8f4dcefb3f573134d05a971b3c7b82383fefa961754514 |
| experiments/results/evaluation-summary.md | deliverable | d76228e28e7252f014c380127bd273eb02e02f558f4ffef510636650999e1202 |
| experiments/results/evaluation.md | deliverable | c73bf93287519a33cd88745e760f0c8603a57691832048d6bec4786d2059d099 |
| experiments/results/summary.md | deliverable | 425dea0938bc95bed8edab608edc569b0c25ca73c16c314ae0fd8fdc2f9db9f9 |
| reports/final-report.md | deliverable | e972bb064f7d1e31ca3a3ec5371b16047ab99b702dcc5129156150b67df02088 |
