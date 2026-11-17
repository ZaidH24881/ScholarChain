package scholarchain.hadoop

import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.mapreduce.Job
import scholarchain.hadoop.TestSupport.*

/**
 * The test-only LocalJobRunner configuration keeps a short client completion poll interval (phase 5
 * work order 06, proposal P1a), so test jobs do not each wait Hadoop's 5000 ms default.
 */
class LocalRepoConfSuite extends munit.FunSuite:

  test("localConf sets the client completion poll interval to the named test constant") {
    val conf = LocalRepo.localConf(tempDir("local-conf-poll"))
    assertEquals(Job.COMPLETION_POLL_INTERVAL_KEY, "mapreduce.client.completion.pollinterval")
    assertEquals(conf.get(Job.COMPLETION_POLL_INTERVAL_KEY), "50")
    assertEquals(Job.getCompletionPollInterval(conf), LocalRepo.CompletionPollIntervalMs)
    assertEquals(LocalRepo.CompletionPollIntervalMs, 50)
  }

  test("without localConf, Hadoop's completion poll interval is the 5000 ms default") {
    assertEquals(Job.getCompletionPollInterval(new Configuration()), 5000)
    assertNotEquals(
      Job.getCompletionPollInterval(LocalRepo.localConf(tempDir("local-conf-default"))),
      5000
    )
  }

  test("localConf keeps the LocalJobRunner settings next to the poll interval") {
    val conf = LocalRepo.localConf(tempDir("local-conf-runner"))
    assertEquals(conf.get("mapreduce.framework.name"), "local")
    assertEquals(conf.get("fs.defaultFS"), "file:///")
  }
