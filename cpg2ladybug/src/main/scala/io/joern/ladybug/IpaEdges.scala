package io.joern.ladybug

import flatgraph.{Edge, GNode}
import flatgraph.traversal.language.*

import scala.collection.mutable

/** Arista derivada de la IPA: `from` y `to` son etiquetas de nodo; `src` y `dst`, ids. */
final case class IpaEdge(label: String, from: String, to: String, src: Long, dst: Long)

/** Deriva las relaciones IPA a partir del stream de aristas del CPG:
  *   - `RET_TO_CALL`: dado `(call)-[:CALL]->(callee)-[:CONTAINS]->(ret)` 
  *     produce `(ret)->(call)`.
  *   - `ARG_TO_PARAM`: dado `(call)-[:ARGUMENT]->(arg)` y `(callee)-[:AST]->(param)`
  *     con `arg.ARGUMENT_INDEX > 0` y `param.INDEX = arg.ARGUMENT_INDEX` produce 
  *     `(arg)->(param)`, para cualquier etiqueta de `arg`.
  *
  * Solo se consideran llamadas a métodos no externos.
  */
final class IpaEdges {
  import IpaEdges.*

  private val internalCalls = mutable.ArrayBuffer.empty[CallSite]
  private val argumentsByCall = 
    mutable.Map.empty[Long, mutable.ArrayBuffer[Argument]]
  private val returnsByMethod = 
    mutable.Map.empty[Long, mutable.ArrayBuffer[Long]]
  private val paramsByMethodIndex = 
    mutable.Map.empty[(Long, Int), mutable.ArrayBuffer[Long]]

  def observe(edge: Edge): Unit = {
    val (src, dst) = (edge.src, edge.dst)

    (edge.label, src.label, dst.label) match {
      case ("CALL", "CALL", "METHOD") if !isExternal(dst) =>
        internalCalls += CallSite(src.id, dst.id)

      case ("ARGUMENT", "CALL", label) =>
        intProperty(dst, "ARGUMENT_INDEX").filter(_ > 0).foreach { index =>
          argumentsByCall.getOrElseUpdate(src.id, mutable.ArrayBuffer.empty) += 
          Argument(dst.id, label, index)
        }

      case ("CONTAINS", "METHOD", "RETURN") =>
        returnsByMethod.getOrElseUpdate(src.id, mutable.ArrayBuffer.empty) += 
        dst.id

      case ("AST", "METHOD", "METHOD_PARAMETER_IN") =>
        intProperty(dst, "INDEX").foreach { index =>
          paramsByMethodIndex.getOrElseUpdate((src.id, index), mutable.ArrayBuffer.empty) += 
          dst.id
        }

      case _ => ()
    }
  }

  def result(): Seq[IpaEdge] = (retToCall ++ argToParam).toSeq.distinct

  private def retToCall: Iterable[IpaEdge] = for {
    CallSite(call, callee) <- internalCalls
    ret <- returnsByMethod.getOrElse(callee, Nil)
  } yield IpaEdge("RET_TO_CALL", "RETURN", "CALL", ret, call)

  private def argToParam: Iterable[IpaEdge] = for {
    CallSite(call, callee) <- internalCalls
    Argument(arg, label, index) <- argumentsByCall.getOrElse(call, Nil)
    param <- paramsByMethodIndex.getOrElse((callee, index), Nil)
  } yield IpaEdge("ARG_TO_PARAM", label, "METHOD_PARAMETER_IN", arg, param)
}

object IpaEdges {

  private case class CallSite(call: Long, callee: Long)

  private case class Argument(id: Long, label: String, index: Int)

  private def isExternal(method: GNode): Boolean =
    method.propertyOption[Boolean]("IS_EXTERNAL").contains(true)

  private def intProperty(node: GNode, name: String): Option[Int] =
    node.propertyOption[Int](name)
}