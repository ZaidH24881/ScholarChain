package scholarchain.tests.contracts

/**
 * MUnit tags for cross-module tests.
 *
 * `AwsLive` marks tests that need live AWS. The build passes `--exclude-tags=AwsLive` to MUnit in
 * every project, so these tests run only under an explicitly enabled, bounded test profile.
 */
object Tags {
  val AwsLive: munit.Tag = new munit.Tag("AwsLive")
}
