package scholarchain.storage.fake

import scala.collection.mutable
import scholarchain.storage.*

/**
 * [[NeighbourhoodReads]] fake for the tests of callers (services). It holds each node's hop in
 * store order (as `bounded-neighbourhood` returns it: links strongest first, works newest first),
 * cuts each to the request's fanout, and runs the same validation and walk as the real read
 * ([[Neighbourhoods.validate]], [[Neighbourhoods.walk]]), so ordering, de-duplication, budget, and
 * truncation behave as in production. A node is known when it is in `researchers`. Faults are
 * injected under the operation name `neighbourhood`; every call is recorded.
 */
final class InMemoryNeighbourhoods(
    researchers: Set[String],
    hops: Map[String, NeighbourhoodHop],
    limits: NeighbourhoodLimits
) extends NeighbourhoodReads:
  val faults                                 = Faults()
  private val seen                           = mutable.ArrayBuffer.empty[NeighbourhoodRequest]
  def requests: Vector[NeighbourhoodRequest] = synchronized(seen.toVector)

  def neighbourhood(request: NeighbourhoodRequest): Either[StorageError, Option[Neighbourhood]] =
    synchronized {
      seen += request
      faults
        .next("neighbourhood")
        .toLeft(())
        .flatMap(_ => Neighbourhoods.validate(request, limits))
        .flatMap { r =>
          Neighbourhoods.walk(
            r,
            id => Right(researchers.contains(id)),
            id =>
              val h = hops.getOrElse(id, NeighbourhoodHop(Vector.empty, Vector.empty))
              Right(
                NeighbourhoodHop(
                  h.links.filter(_.link.window == r.window).take(r.fanout),
                  h.works.take(r.fanout)
                )
              )
          )
        }
    }
