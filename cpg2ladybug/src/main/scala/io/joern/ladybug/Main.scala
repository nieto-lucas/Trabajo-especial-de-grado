package io.joern.ladybug

import io.shiftleft.codepropertygraph.cpgloading.CpgLoader

import java.nio.file.{Path, Paths}
import scala.util.Using

object Main {

  private val Usage = "Uso: cpg2ladybug <cpg.bin> <output-dir>"

  private final case class Cli(cpg: Path, output: Path)

  def main(args: Array[String]): Unit =
    parse(args) match {
      case Right(cli) => run(cli)
      case Left(error) =>
        Console.err.println(s"$error\n$Usage")
        sys.exit(2)
    }

  private def parse(args: Array[String]): Either[String, Cli] =
    args match {
      case Array(cpg, output) => Right(Cli(Paths.get(cpg), Paths.get(output)))
      case _ => Left(s"Se esperaban 2 argumentos y se recibieron ${args.length}")
    }

  private def run(cli: Cli): Unit =
    Using.resource(CpgLoader.load(cli.cpg.toString)) { cpg =>
      println(s"Exportando ${cli.cpg.toAbsolutePath} en ${cli.output.toAbsolutePath} ... \n")

      val result = new LadybugParquetExporter().runExport(cpg.graph, cli.output)

      println(s"Nodos exportados:   ${result.nodeCount}")
      println(s"Aristas exportadas: ${result.edgeCount}")
      println(s"Archivos generados: ${result.files.size} en ${cli.output.toAbsolutePath} \n")
      result.additionalInfo.foreach(println)
    }
}