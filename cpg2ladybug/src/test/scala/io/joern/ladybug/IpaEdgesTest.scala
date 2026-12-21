package io.joern.ladybug

import flatgraph.Edge
import io.joern.c2cpg.testfixtures.C2CpgSuite
import io.shiftleft.codepropertygraph.generated.Cpg
import io.shiftleft.codepropertygraph.generated.nodes.{CfgNode, MethodParameterIn}
import io.shiftleft.semanticcpg.language.*

class IpaEdgesTest extends C2CpgSuite {

  implicit val resolver: NoResolve.type = NoResolve

  private def derive(edges: Iterator[Edge]): Seq[IpaEdge] = {
    val ipa = new IpaEdges
    edges.foreach(ipa.observe)
    ipa.result()
  }

  /** Aristas derivadas como pares de código. Es una lista para detectar repetidas. */
  private def edges(cpg: Cpg, label: String): Seq[(String, String)] = {
    val code = cpg.graph.allNodes.collect {
      case param: MethodParameterIn => param.id -> paramName(param)
      case node: CfgNode            => node.id -> node.code.stripSuffix(";")
    }.toMap

    derive(cpg.graph.allEdges)
      .filter(_.label == label)
      .map(edge => code(edge.src) -> code(edge.dst))
  }

  /** `add:x` es el parámetro `x` de `add`; `log:...` es su parte variádica. */
  private def paramName(param: MethodParameterIn): String =
    s"${param.method.name}:${if (param.isVariadic) "..." else param.name}"

  private def argToParam(cpg: Cpg) = edges(cpg, "ARG_TO_PARAM")

  private def retToCall(cpg: Cpg) = edges(cpg, "RET_TO_CALL")

  "IpaEdges" should {

    "link arguments and returns at every call site" in {
      val cpg = code("""
        |int add(int x, int y) {
        |  return x + y;
        |}
        |int main(void) {
        |  int a = 1;
        |  add(a, 2);
        |  return add(3, a + 4);
        |}""".stripMargin)

      argToParam(cpg) should contain theSameElementsAs Seq(
        "a"     -> "add:x",
        "2"     -> "add:y",
        "3"     -> "add:x",
        "a + 4" -> "add:y",
      )
      retToCall(cpg) should contain theSameElementsAs Seq(
        "return x + y" -> "add(a, 2)",
        "return x + y" -> "add(3, a + 4)",
      )
    }

    "link nested calls" in {
      val cpg = code("""
        |int inc(int n) { return n + 1; }
        |int twice(int n) { return n * 2; }
        |int main(void) { return twice(inc(5)); }
        |""".stripMargin)

      argToParam(cpg) should contain theSameElementsAs Seq(
        "5" -> "inc:n", 
        "inc(5)" -> "twice:n"
      )
      retToCall(cpg) should contain theSameElementsAs Seq(
        "return n + 1" -> "inc(5)",
        "return n * 2" -> "twice(inc(5))",
      )
    }

    "link every return of a recursive function" in {
      val cpg = code("""
        |int fact(int n) {
        |  if (n < 2) { return 1; }
        |  return n * fact(n - 1);
        |}
        |int main(void) { return fact(5); }
        |""".stripMargin)

      argToParam(cpg) should contain theSameElementsAs Seq(
        "5" -> "fact:n",
        "n - 1" -> "fact:n"
      )
      retToCall(cpg) should contain theSameElementsAs Seq(
        "return 1"               -> "fact(5)",
        "return 1"               -> "fact(n - 1)",
        "return n * fact(n - 1)" -> "fact(5)",
        "return n * fact(n - 1)" -> "fact(n - 1)",
      )
    }

    "link all remaining arguments to a variadic parameter" in {
      val cpg = code("""
        |int log_all(int level, ...) { return level; }
        |int main(void) { return log_all(1, 2, 3); }
        |""".stripMargin)

      argToParam(cpg) should contain theSameElementsAs Seq(
        "1" -> "log_all:level",
        "2" -> "log_all:...",
        "3" -> "log_all:...",
      )
    }

    "link calls to a function defined in another file" in {
      val cpg = code(
        """
        |int read_value(int fd);
        |int main(void) { return read_value(3); }
        |""".stripMargin,
        "main.c",
      ).moreCode("int read_value(int fd) { return fd; }", "reader.c")

      argToParam(cpg) shouldBe Seq("3" -> "read_value:fd")
      retToCall(cpg) shouldBe Seq("return fd" -> "read_value(3)")
    }

    "not derive RET_TO_CALL for a void function" in {
      val cpg = code("""
        |void reset(int *p) { *p = 0; }
        |int main(void) { int a; reset(&a); return a; }
        |""".stripMargin)

      argToParam(cpg) shouldBe Seq("&a" -> "reset:p")
      retToCall(cpg) shouldBe empty
    }

    "not derive edges for external functions" in {
      val cpg = code("""
        |int main(void) {
        |  char buf[10];
        |  strcpy(buf, getenv("HOME"));
        |  return 0;
        |}""".stripMargin)

      argToParam(cpg) shouldBe empty
      retToCall(cpg) shouldBe empty
    }

    // Joern no resuelve el destino: la llamada no tiene arista CALL.
    "not derive edges for calls through a function pointer" in {
      val cpg = code("""
        |int inc(int n) { return n + 1; }
        |int main(void) {
        |  int (*fp)(int) = inc;
        |  return fp(5);
        |}""".stripMargin)

      argToParam(cpg) shouldBe empty
      retToCall(cpg) shouldBe empty
    }

    "derive the same edges for any edge order" in {
      val cpg = code("""
        |int add(int x, int y) { return x + y; }
        |int main(void) { return add(1, 2); }
        |""".stripMargin)
      val stream = cpg.graph.allEdges.toSeq

      derive(stream.iterator) should have size 3
      derive(stream.reverseIterator) should contain theSameElementsAs derive(stream.iterator)
    }

    // `argument` es el paso que usa reachableBy en Joern para ir de parámetros a argumentos.
    "agree with Joern's param.argument" in {
      val cpg = code("""
        |int add(int x, int y) { return x + y; }
        |int log_all(int level, ...) { return level; }
        |int fact(int n) { return n < 2 ? 1 : n * fact(n - 1); }
        |int main(void) {
        |  log_all(1, add(2, 3), fact(4), "end");
        |  printf("%d", add(fact(5), 6));
        |  return 0;
        |}""".stripMargin)

      val expected = for {
        param <- cpg.parameter.l if !param.method.isExternal
        arg   <- param.argument.l
      } yield (arg.id, param.id)

      expected should not be empty
      derive(cpg.graph.allEdges)
        .filter(_.label == "ARG_TO_PARAM")
        .map(edge => (edge.src, edge.dst)) should contain theSameElementsAs expected
    }
  }
}