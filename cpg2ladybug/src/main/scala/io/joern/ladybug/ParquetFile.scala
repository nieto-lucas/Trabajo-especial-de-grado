package io.joern.ladybug

import flatgraph.formats.iterableForList
import org.apache.avro.Schema as AvroSchema
import org.apache.avro.generic.{GenericData, GenericRecord}
import org.apache.hadoop.conf.Configuration
import org.apache.hadoop.fs.Path as HadoopPath
import org.apache.parquet.avro.{AvroParquetWriter, AvroWriteSupport}
import org.apache.parquet.hadoop.ParquetFileWriter
import org.apache.parquet.hadoop.metadata.CompressionCodecName
import org.apache.parquet.hadoop.util.HadoopOutputFile

import java.nio.file.Path
import scala.jdk.CollectionConverters.*

private class ParquetFile(path: Path, columns: Seq[Column]) extends AutoCloseable {
  private val recordSchema = AvroSchema.createRecord(
    "Row",
    null,
    null,
    false,
    columns.map(
      column => new AvroSchema.Field(column.name, avroSchema(column), null, null)
    ).asJava
  )

  private val writer = {
    val conf = new Configuration()
    conf.setBoolean(AvroWriteSupport.WRITE_OLD_LIST_STRUCTURE, false)

    AvroParquetWriter
      .builder[GenericRecord](
        HadoopOutputFile.fromPath(new HadoopPath(path.toUri), conf)
      )
      .withSchema(recordSchema)
      .withDataModel(GenericData.get())
      .withConf(conf)
      .withCompressionCodec(CompressionCodecName.SNAPPY)
      .withWriteMode(ParquetFileWriter.Mode.OVERWRITE)
      .build()
  }

  def write(values: Seq[Option[Any]]): Unit = {
    val record = new GenericData.Record(recordSchema)
    columns.zip(values).zipWithIndex.foreach { case ((column, value), index) =>
      record.put(index, value.flatMap(toAvro(column, _)).orNull)
    }
    writer.write(record)
  }

  override def close(): Unit = writer.close()

  private def avroSchema(column: Column): AvroSchema = {
    val scalar = AvroSchema.create(column.columnType match {
      case ColumnType.Bool    => AvroSchema.Type.BOOLEAN
      case ColumnType.Int32   => AvroSchema.Type.INT
      case ColumnType.Int64   => AvroSchema.Type.LONG
      case ColumnType.Float32 => AvroSchema.Type.FLOAT
      case ColumnType.Float64 => AvroSchema.Type.DOUBLE
      case ColumnType.Str     => AvroSchema.Type.STRING
    })

    AvroSchema.createUnion(
      AvroSchema.create(AvroSchema.Type.NULL),
      if (column.isList) AvroSchema.createArray(scalar) else scalar
    )
  }

  private def toAvro(column: Column, value: Any): Option[AnyRef] =
    if (column.isList) {
      Some(iterableForList.lift(value).getOrElse(Seq(value))
        .map(toAvroScalar(column.columnType, _)).toList.asJava)
    } else {
      (value match {
        case values: Iterable[?] => values.headOption
        case scalar              => Some(scalar)
      }).map(toAvroScalar(column.columnType, _))
    }

  private def toAvroScalar(columnType: ColumnType, value: Any): AnyRef = 
    columnType match {
      case ColumnType.Bool    => java.lang.Boolean.valueOf(value.toString)
      case ColumnType.Int32   => Int.box(value.asInstanceOf[Number].intValue)
      case ColumnType.Int64   => Long.box(value.asInstanceOf[Number].longValue)
      case ColumnType.Float32 => Float.box(value.asInstanceOf[Number].floatValue)
      case ColumnType.Float64 => Double.box(value.asInstanceOf[Number].doubleValue)
      case ColumnType.Str     => value.toString
    }
}