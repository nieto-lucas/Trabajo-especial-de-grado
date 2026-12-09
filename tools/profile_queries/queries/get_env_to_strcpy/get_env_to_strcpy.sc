// get_env_to_strcpy.sc
// Uso: joern --script get_env_to_strcpy.sc --param cpgFile=/ruta/cpg.bin
@main def exec(cpgFile: String, warmup: Int = 2, runs: Int = 10): Unit = {
  importCpg(cpgFile)

  def query: List[_] = {
    def source = cpg.call.methodFullName("getenv")
    def sink   = cpg.call.methodFullName("strcpy").argument(2)
    sink.reachableBy(source).l
  }

  def timed(): (Double, Int) = {
    val t0 = System.nanoTime()
    val n  = query.size // `.l` ya fuerza la traversal
    ((System.nanoTime() - t0) / 1e6, n)
  }

  val (coldMs, coldN) = timed()
  (1 to warmup).foreach(_ => timed())
  val hot = (1 to runs).map(_ => timed())
  val hotMs = hot.map(_._1).sorted

  println(
    s"""{"cold_ms": $coldMs, "hot_ms": [${hotMs.mkString(", ")}], 
    "median_ms": ${hotMs(hotMs.size / 2)}, "results": $coldN}"""
  )
}