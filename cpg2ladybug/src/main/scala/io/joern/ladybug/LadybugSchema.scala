package io.joern.ladybug

import flatgraph.Edge.Direction
import flatgraph.FormalQtyType.*
import flatgraph.Schema

import ColumnType.*

/** Esquema de LadybugDB derivado de un [[flatgraph.Schema]].
  *
  * Las tablas de nodos y de relaciones salen del schema, que en la práctica es
  * el `GraphSchema` generado de CPG con el que `CpgLoader` carga el grafo. 
  * flatgraph no informa los extremos de cada relación, así que se reciben ya 
  * observados en [[ddl]].
  */
final class LadybugSchema(schema: Schema) {
  import LadybugSchema.*

  val nodeLabels: Seq[String] = schema.nodeLabels.sorted

  val nodeTables: Seq[NodeTable] = nodeLabels.map { label =>
    NodeTable(label, TableRenames.getOrElse(label, label), nodeProperties(label))
  }

  /** Propiedades sin tipo soportado: no se exportan. */
  val unsupported: Seq[String] = for {
    label <- nodeLabels
    name <- propertyNames(label)
    if propertyColumn(label, name).isEmpty
  } yield s"$label.$name"

  private val tableByLabel: Map[String, NodeTable] =
    nodeTables.map(table => table.label -> table).toMap

  val relLabels: Seq[String] = (edgeLabels ++ DerivedRels).distinct.sorted

  val relProperties: Map[String, Column] =
    relLabels.flatMap(label => edgeColumn(label).map(label -> _)).toMap

  private val placeholder: String = nodeTables.head.name

  require(
    nodeTables.forall(table => !relLabels.contains(table.name)),
    "Hay nombres usados a la vez por una tabla de nodos y una de relaciones",
  )

  def nodeTable(label: String): NodeTable = tableByLabel(label)

  def rel(label: String, fromLabel: String, toLabel: String): Rel =
    Rel(label, nodeTable(fromLabel).name, nodeTable(toLabel).name)

  def relColumns(label: String): Seq[Column] =
    Seq(Column("from", Int64), Column("to", Int64)) ++ relProperties.get(label)

  def ddl(observed: Iterable[Rel]): String = {
    val endpoints = observed.groupBy(_.label)
    val nodeStatements = nodeTables.map(nodeDdl)
    val relStatements = relLabels.map(label => 
      relDdl(label, endpoints.getOrElse(label, Nil))
    )

    (nodeStatements ++ relStatements).mkString("", "\n", "\n")
  }

  def copy(rel: Rel): String =
    s"""COPY ${quote(rel.label)} FROM "${rel.fileName}" (from='${rel.from}', to='${rel.to}');"""

  private def nodeDdl(table: NodeTable): String = {
    val columns = table.columns.map(column => 
      s"${quote(column.name)} ${column.ladybugType}"
    )

    s"CREATE NODE TABLE ${quote(table.name)} (${(columns :+ "PRIMARY KEY (`id`)").mkString(", ")});"
  }

  private def relDdl(label: String, observed: Iterable[Rel]): String = {
    val pairs =
      if (observed.isEmpty) Seq(Rel(label, placeholder, placeholder))
      else observed.toSeq.sortBy(rel => (rel.from, rel.to))
    
    val property = 
      relProperties.get(label)
        .map(column => s"${quote(column.name)} ${column.ladybugType}")
    
    val clauses = 
      pairs.map(rel => s"FROM ${quote(rel.from)} TO ${quote(rel.to)}") ++ 
      property

    s"CREATE REL TABLE ${quote(label)} (${clauses.mkString(", ")});"
  }

  private def edgeLabels: Seq[String] = schema.edgeKinds.map(schema.getEdgeLabel(0, _))

  private def propertyNames(label: String): Seq[String] =
    schema.getNodePropertyNames(label).toSeq.sorted

  private def nodeProperties(label: String): Seq[Column] =
    propertyNames(label).flatMap(propertyColumn(label, _))

  private def propertyColumn(label: String, name: String): Option[Column] = {
    val nodeKind = schema.getNodeKindByLabel(label)
    val propertyKind = schema.getPropertyKindByName(name)
    val isList = schema.getNodePropertyFormalQuantity(nodeKind, propertyKind) == QtyMulti

    scalarType(schema.getNodePropertyFormalType(nodeKind, propertyKind))
      .map(Column(name, _, isList))
  }

  private def edgeColumn(label: String): Option[Column] = 
    for {
      name <- schema.getEdgePropertyName(label)
      edgeKind = schema.getEdgeKindByLabel(label)
      columnType <- arrayType(schema.allocateEdgeProperty(0, Direction.Outgoing, edgeKind, 0))
    } yield Column(name, columnType)
}

object LadybugSchema {
  /** Nodos `CALL` colisiona con la relación `CALL`. */
  val TableRenames: Map[String, String] = Map("CALL" -> "CALL_NODE")

  /** Relaciones que no están en flatgraph y se derivan en [[IpaEdges]]*/
  val DerivedRels: Seq[String] = Seq("RET_TO_CALL", "ARG_TO_PARAM")

  private def quote(identifier: String): String = s"`$identifier`"

  private def scalarType(formal: FormalType): Option[ColumnType] = 
    formal match {
      case BoolType | _: BoolTypeWithDefault => Some(Bool)
      case ByteType | ShortType | IntType => Some(Int32)
      case _: ByteTypeWithDefault | _: ShortTypeWithDefault | _: IntTypeWithDefault => Some(Int32)
      case LongType | _: LongTypeWithDefault => Some(Int64)
      case FloatType | _: FloatTypeWithDefault => Some(Float32)
      case DoubleType | _: DoubleTypeWithDefault => Some(Float64)
      case StringType | _: StringTypeWithDefault => Some(Str)
      case NothingType | RefType => None
    }

  private def arrayType(prototype: Array[?]): Option[ColumnType] = 
    prototype match {
      case _: Array[Boolean] => Some(Bool)
      case _: Array[Byte] | _: Array[Short] | _: Array[Int] => Some(Int32)
      case _: Array[Long] => Some(Int64)
      case _: Array[Float] => Some(Float32)
      case _: Array[Double] => Some(Float64)
      case _: Array[String] => Some(Str)
      case _ => None
    }
}