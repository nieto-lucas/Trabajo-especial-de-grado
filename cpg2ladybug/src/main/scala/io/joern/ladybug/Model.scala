package io.joern.ladybug

enum ColumnType(val ladybug: String) {
  case Bool    extends ColumnType("BOOLEAN")
  case Int32   extends ColumnType("INT32")
  case Int64   extends ColumnType("INT64")
  case Float32 extends ColumnType("FLOAT")
  case Float64 extends ColumnType("DOUBLE")
  case Str     extends ColumnType("STRING")
}

final case class Column(
  name: String, 
  columnType: ColumnType, 
  isList: Boolean = false
) {
  def ladybugType: String = 
    if (isList) s"${columnType.ladybug}[]" else columnType.ladybug
}

final case class NodeTable(label: String, name: String, properties: Seq[Column]) {
  def columns: Seq[Column] = Column("id", ColumnType.Int64) +: properties
  def fileName: String     = NodeTable.fileName(name)
}

object NodeTable {
  def fileName(name: String): String = s"nodes_$name.parquet"
}

final case class Rel(label: String, from: String, to: String) {
  def fileName: String = s"edges_${label}_${from}_$to.parquet"
}