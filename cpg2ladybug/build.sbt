name         := "ladybug-export"
organization := "io.joern"
version      := "0.1.0"
scalaVersion := "3.9.0"

val cpgVersion       = "1.7.79"
val flatgraphVersion = "0.1.36"
val parquetVersion   = "1.15.2"
val hadoopVersion    = "3.4.3"

val joernVersion     = "4.0.706"
val scalaTestVersion = "3.2.18"

libraryDependencies ++= Seq(
  "io.shiftleft"      %% "codepropertygraph-schema" % cpgVersion,
  "io.shiftleft"      %% "codepropertygraph"        % cpgVersion,
  "io.joern"          %% "flatgraph-formats"        % flatgraphVersion,
  "org.apache.parquet" % "parquet-avro"             % parquetVersion,
  ("org.apache.hadoop" % "hadoop-common"            % hadoopVersion).exclude("org.slf4j", "slf4j-reload4j"),
  "org.slf4j"          % "slf4j-nop"                % "2.0.17",

  // ScalaTest
  "org.scalatest" %% "scalatest" % "3.2.18" % Test,

  // Joern test fixtures
  "io.joern" %% "semanticcpg" % joernVersion % Test,
  "io.joern" %% "x2cpg" % joernVersion % Test,
  "io.joern" %% "dataflowengineoss" % joernVersion % Test,
  "io.joern" %% "c2cpg" % joernVersion % Test,
  ("io.joern" %% "semanticcpg" % joernVersion % Test).classifier("tests"),
  ("io.joern" %% "x2cpg" % joernVersion % Test).classifier("tests"),
  ("io.joern" %% "dataflowengineoss" % joernVersion % Test).classifier("tests"),
  ("io.joern" %% "c2cpg" % joernVersion % Test).classifier("tests")
)

enablePlugins(JavaAppPackaging)

executableScriptName    := "cpg2ladybug"
Compile / mainClass     := Some("io.joern.ladybug.Main")
Universal / javaOptions ++= Seq("-J-Xmx4G")