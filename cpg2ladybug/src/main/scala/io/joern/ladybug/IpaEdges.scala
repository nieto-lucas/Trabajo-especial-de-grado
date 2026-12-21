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
  private val argumentsByCall = new Index[Argument]
  private val returnsByMethod = new Index[Long]
  private val paramsByMethod = new Index[Parameter]

  def observe(edge: Edge): Unit = {
    val (src, dst) = (edge.src, edge.dst)

    (edge.label, src.label, dst.label) match {
      case ("CALL", "CALL", "METHOD") if !isExternal(dst) =>
        internalCalls += CallSite(src.id, dst.id)

      case ("ARGUMENT", "CALL", label) =>
        intProperty(dst, "ARGUMENT_INDEX").filter(_ > 0).foreach { index =>
          argumentsByCall.add(src.id, Argument(dst.id, label, index))
        }

      case ("CONTAINS", "METHOD", "RETURN") =>
        returnsByMethod.add(src.id, dst.id)

      case ("AST", "METHOD", "METHOD_PARAMETER_IN") =>
        intProperty(dst, "INDEX").foreach { index =>
          paramsByMethod.add(src.id, Parameter(dst.id, index, isVariadic(dst)))
        }

      case _ => ()
    }
  }

  def result(): Seq[IpaEdge] = (retToCall ++ argToParam).toSeq.distinct

  private def retToCall: Iterable[IpaEdge] = for {
    CallSite(call, callee) <- internalCalls
    ret <- returnsByMethod(callee)
  } yield IpaEdge("RET_TO_CALL", "RETURN", "CALL", ret, call)

  private def argToParam: Iterable[IpaEdge] = for {
    CallSite(call, callee) <- internalCalls
    arg   <- argumentsByCall(call)
    param <- paramsByMethod(callee) if param.accepts(arg)
  } yield IpaEdge("ARG_TO_PARAM", arg.label, "METHOD_PARAMETER_IN", arg.id, param.id)
}

object IpaEdges {

  /** Multimapa por id de nodo. Una clave ausente equivale a una secuencia vacía. */
  private[ladybug] final class Index[A] extends (Long => collection.Seq[A]) {
    private val values = mutable.LongMap.empty[mutable.ArrayBuffer[A]]

    def add(key: Long, value: A): Unit =
      values.getOrElseUpdate(key, mutable.ArrayBuffer.empty) += value

    def apply(key: Long): collection.Seq[A] = values.getOrElse(key, Nil)
  }

  private case class CallSite(call: Long, callee: Long)

  private case class Argument(id: Long, label: String, index: Int)

  private case class Parameter(id: Long, index: Int, isVariadic: Boolean) {
    def accepts(argument: Argument): Boolean = 
      index == argument.index || (isVariadic && index < argument.index)
  }

  private def isVariadic(param: GNode): Boolean =
    param.propertyOption[Boolean]("IS_VARIADIC").contains(true)

  private def isExternal(method: GNode): Boolean =
    method.propertyOption[Boolean]("IS_EXTERNAL").contains(true)

  private def intProperty(node: GNode, name: String): Option[Int] =
    node.propertyOption[Int](name)
}