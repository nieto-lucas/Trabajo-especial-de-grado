package io.joern.ladybug
 
import flatgraph.formats.{ExportResult, Exporter, writeFile}
import flatgraph.traversal.language.*
import flatgraph.{Edge, GNode, Schema}
 
import java.nio.file.{Files, Path}
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** Exporta un grafo flatgraph a un directorio listo para `IMPORT DATABASE` 
  * de LadybugDB:
  *   - `schema.cypher`: DDL de tablas de nodos y de relaciones
  *   - `nodes_<TABLA>.parquet`: los importa LadybugDB sin `COPY` explícito
  *   - `edges_<REL>_<FROM>_<TO>.parquet`: uno por par de extremos
  *   - `copy.cypher`: únicamente los `COPY` de las aristas
  *
  * El esquema sale del `Schema` del grafo (ver [[LadybugSchema]]) y los 
  * extremos de cada relación, de las aristas que se recorren.
  */
class LadybugParquetExporter extends Exporter {
  import LadybugParquetExporter.*

  override def defaultFileExtension: String = "parquet"

  override def runExport(
    schema: Schema,
    nodes: IterableOnce[GNode],
    edges: IterableOnce[Edge],
    outputRootDirectory: Path,
  ): ExportResult = {
    Files.createDirectories(outputRootDirectory)

    val ladybug = new LadybugSchema(schema)
    deletePreviousExport(outputRootDirectory)

    val exportedNodes = exportNodes(ladybug, nodes, outputRootDirectory)
    val exportedEdges = exportEdges(ladybug, edges, outputRootDirectory)

    val schemaFile = outputRootDirectory.resolve("schema.cypher")
    val copyFile = outputRootDirectory.resolve("copy.cypher")

    writeFile(schemaFile, ladybug.ddl(exportedEdges.rels))
    writeFile(copyFile, exportedEdges.rels.map(ladybug.copy).mkString("", "\n", "\n"))

    ExportResult(
      nodeCount = exportedNodes.count,
      edgeCount = exportedEdges.count,
      files = Seq(schemaFile, copyFile) ++ exportedNodes.files ++ exportedEdges.files,
      additionalInfo = Some(
        report(ladybug, outputRootDirectory, exportedEdges.rels.size)
      ),
    )
  }

  private def deletePreviousExport(dir: Path): Unit =
    Using.resource(Files.list(dir)) { paths => 
      paths.iterator.asScala
        .filter(path => ExportedFile.matches(path.getFileName.toString))
        .toList
        .foreach(Files.delete)
    }

  private def exportNodes(
    ladybug: LadybugSchema, 
    nodes: IterableOnce[GNode], 
    dir: Path
  ): ExportedNodes = {
    val files = mutable.LinkedHashMap.empty[String, ParquetFile]
    var count = 0

    Using.Manager { use =>
      for (node <- nodes.iterator) {
        val table = ladybug.nodeTable(node.label)
        val file = files.getOrElseUpdate(
          table.name, 
          use(new ParquetFile(dir.resolve(table.fileName), table.columns))
        )

        file.write(
          Some(node.id) +: 
          table.properties.map(property => node.propertyOption[Any](property.name))
        )
        count += 1
      }
    }.get

    ExportedNodes(
      count, 
      files.keys.toSeq.map(name => dir.resolve(NodeTable.fileName(name)))
    )
  }

  private def exportEdges(
    ladybug: LadybugSchema, 
    edges: IterableOnce[Edge], 
    dir: Path
  ): ExportedEdges = {
    val files = mutable.LinkedHashMap.empty[Rel, ParquetFile]
    val ipa = new IpaEdges
    var count = 0

    Using.Manager { use =>
      def write(rel: Rel, values: Seq[Option[Any]]): Unit = {
        val file = files.getOrElseUpdate(
          rel, 
          use(new ParquetFile(dir.resolve(rel.fileName), ladybug.relColumns(rel.label)))
        )
        file.write(values)
        count += 1
      }

      for (edge <- edges.iterator) {
        ipa.observe(edge)
        val rel = ladybug.rel(edge.label, edge.src.label, edge.dst.label)
        val property = ladybug.relProperties.get(rel.label).map(_ => edge.propertyMaybe)
        write(
          rel, 
          Seq(Some(edge.src.id), Some(edge.dst.id)) ++ property
        )
      }

      for (edge <- ipa.result()) {
        val rel = ladybug.rel(edge.label, edge.from, edge.to)
        write(rel, Seq(Some(edge.src), Some(edge.dst)))
      }
    }.get

    val rels = files.keys.toSeq.sortBy(rel => (rel.label, rel.from, rel.to))

    ExportedEdges(count, rels, rels.map(rel => dir.resolve(rel.fileName)))
  }

  private def report(ladybug: LadybugSchema, dir: Path, relPairs: Int): String = {
    val unsupported =
      if (ladybug.unsupported.isEmpty) 
        ""
      else 
        ladybug.unsupported.mkString(
          "\nPropiedades sin tipo soportado (omitidas):\n  ", "\n  ", "\n"
        )

    s"""Instrucciones para importar el export en LadybugDB:
       |```
       |IMPORT DATABASE '${dir.toAbsolutePath}';
       |```
       |
       |Tablas de nodos: ${ladybug.nodeTables.size}.
       |Tablas de relaciones: ${ladybug.relLabels.size} ($relPairs pares de extremos observados).
       |$unsupported
    """.stripMargin
  }

  private case class ExportedNodes(count: Int, files: Seq[Path])

  private case class ExportedEdges(count: Int, rels: Seq[Rel], files: Seq[Path])
}

object LadybugParquetExporter {

  /** Archivos que genera el export */
  private val ExportedFile = 
    """(schema|copy)\.cypher|(nodes|edges)_.+\.parquet""".r
}