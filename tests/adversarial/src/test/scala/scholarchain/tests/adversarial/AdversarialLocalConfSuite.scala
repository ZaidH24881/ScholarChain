package scholarchain.tests.adversarial

import org.apache.hadoop.mapreduce.Job

/**
 * Work order 07 (phase 5, P1b): `Adv.localConf` sets the client completion poll interval, so local
 * adversarial jobs do not wait Hadoop's 5000 ms default after finishing. The settings that make the
 * jobs local are kept.
 */
class AdversarialLocalConfSuite extends munit.FunSuite:

  test("localConf sets mapreduce.client.completion.pollinterval to the named constant (50 ms)") {
    val c = Adv.localConf()
    assertEquals(Job.COMPLETION_POLL_INTERVAL_KEY, "mapreduce.client.completion.pollinterval")
    assertEquals(Adv.CompletionPollIntervalMs, 50)
    assertEquals(c.get(Job.COMPLETION_POLL_INTERVAL_KEY), "50")
    // The value Job.waitForCompletion actually uses; it falls back to 5000 for values below 1.
    assertEquals(Job.getCompletionPollInterval(c), 50)
    assertNotEquals(Job.getCompletionPollInterval(c), 5000)
  }

  test("a job built from localConf inherits the poll interval and the local runner settings") {
    val job = Job.getInstance(Adv.localConf(Map("scholarchain.adv.probe" -> "kept")))
    val jc  = job.getConfiguration
    assertEquals(Job.getCompletionPollInterval(jc), Adv.CompletionPollIntervalMs)
    assertEquals(jc.get("mapreduce.framework.name"), "local")
    assertEquals(jc.get("fs.defaultFS"), "file:///")
    assertEquals(jc.get("scholarchain.adv.probe"), "kept")
  }
