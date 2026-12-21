package io.joern.ladybug

import io.joern.c2cpg.testfixtures.C2CpgSuite
import io.shiftleft.codepropertygraph.generated.Cpg

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Using

class LadybugParquetExporterTest extends C2CpgSuite {

  private def withTempDir(test: Path => Unit): Unit = {
    val dir = Files.createTempDirectory("cpg2ladybug")
    try 
      test(dir)
    finally 
      Using.resource(Files.walk(dir))(
        _.iterator.asScala.toSeq.reverse.foreach(Files.delete(_))
      )
  }

  private def runExport(cpg: Cpg, dir: Path): Unit =
    new LadybugParquetExporter().runExport(cpg.graph, dir)

  private def files(dir: Path, prefix: String): Set[String] =
    Using.resource(Files.list(dir))(
      _.iterator.asScala.map(_.getFileName.toString).toSet
    ).filter(name => name.startsWith(prefix) && name.endsWith(".parquet"))

  private val program = """
    |int add(int x, int y) { return x + y; }
    |int main(void) { return add(1, 2); }
    |""".stripMargin

  "LadybugParquetExporter" should {

    "reference every edge file exactly once in copy.cypher" in withTempDir { dir =>
      runExport(code(program), dir)

      val copied = """FROM "([^"]+)"""".r
        .findAllMatchIn(Files.readString(dir.resolve("copy.cypher")))
        .map(_.group(1))
        .toSeq

      copied should contain theSameElementsAs files(dir, "edges_").toSeq
      copied should contain allOf (
        "edges_ARG_TO_PARAM_LITERAL_METHOD_PARAMETER_IN.parquet",
        "edges_RET_TO_CALL_RETURN_CALL_NODE.parquet",
      )
    }

    // IMPORT DATABASE carga todo nodes_<TABLA>.parquet presente, aunque sea de otro CPG.
    "leave no files from a previous export in the same directory" in withTempDir { root =>
      val (clean, reused) = (root.resolve("clean"), root.resolve("reused"))
      val small = code("void f(void) {}")

      runExport(small, clean)
      runExport(code(program), reused)
      runExport(small, reused)

      files(reused, "nodes_") shouldBe files(clean, "nodes_")
      files(reused, "edges_") shouldBe files(clean, "edges_")
    }
  }
}