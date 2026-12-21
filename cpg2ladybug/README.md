# Exportador de cpg flatgrpah a Ladybug DB:

Este directorio posee archivos para exportar un cpg flatgraph a un formato compatible con el import de Ladybug DB.

## Requerimientos previos:

- Java >= 25
- Sbt >= 2.0.8 (Recomendado para compilar la herramienta)

## Organización de la herramienta:

```
cpg2ladybug/
├── build.sbt
├── project
│   ├── build.properties
│   └── plugins.sbt
│  
└── src/main/scala/io/joern/ladybug/
    ├── LadybugParquetExporter.scala
    ├── LadybugSchema.scala
    ├── ParquetFile.scala
    ├── IpaEdges.scala
    └── Main.scala
```

## ¿ Cómo usar la herramienta ?

### 1) Compilar la herramienta:

```bash
sbt stage
ln -sf "$PWD/target/out/jvm/scala-3.9.0/ladybug-export/universal/stage/bin/cpg2ladybug" $HOME/.local/bin/cpg2ladybug
```

### 2) Con un cpg extraido usando `joern-parse`, ejecutar:

```bash
cpg2ladybug <cpg.bin> <output-dir>
```

Esto debería generar un directorio de la forma:

```
<output-dir>/
├── schema.cypher
├── copy.cypher
├── nodes_<TABLA1>.parquet
├── nodes_<TABLA2>.parquet
│       ...
├── edges_<REL1>_<FROM>_<TO>.parquet
└── edges_<REL2>_<FROM>_<TO>.parquet
        ...
```

### 3) En la una base de datos nueva ejecutar:

```cypher
IMPORT DATABASE '<output-dir>';
```

Esto debería generar:

| result</br>STRING                     |
|---------------------------------------|
| Imported database successfully.       |

> El directorio de archivos parquet permite importar bases de datos en memoria (`lbug :memory:`)

## Detalles de implementación:

Esta herramienta surge de la necesidad de tener una fuente confiable para crear esquemas para los cpgs y contar con un formato pensado para Ladybug. 

Otras alternativas, como utilizar `joern-export` con `--format neo4jcsv`, creaban formatos de exportación que no eran compatibles, con lo cuál se requería post-procesar los archivos para llevarlos a un formato csv y/o parquet. Asimismo, ningún formato dentro de `joern-export` brindaba esquemas fijos para crear tablas de nodos y relaciones. 

Esto último, es particularmente importante porque da lugar a dos opciónes:

- Inferir las tablas a partir de los datos de exportación disponibles.
- Tener esquemas fijos que creen tablas incluso si no existen nodos o relaciones.

El problema de la primera opción radica en que las queries pasan a depender de los esquemas inferidos. Es decir, si una consulta usará una tabla que no existe en los datos exportados (Por ej. se trabaja sobre un archivo con funciones sin expresiones de retorno y por ende sin nodos `RETURN`), se genería un error en lugar de no dar resultados.

La segunda opción evita estos problemas entre queries, pero no hay ninguna herramienta en el repo `codepropertygraph` que exponga el esquema de cpg completo incluyendo las restricciones de tipos de nodos entrantes y salientes admite cada realación. 

Sin embargo, esa información es accedible desde la API de flatgraph, por lo cuál, usando `Neo4jCsvExporter` cómo referencia, se implementó la clase `LadybugParquetExporter` que genera un directorio con los siguientes archivos:

- `schema.cypher`: Scipt Cypher con las tablas listas para importar

- `copy.cypher`: Script Cypher únicamente con sentencias `COPY FROM` para relaciones.

- `nodes_*.parquet`: Archivos parquet con datos que representan los nodos en Ladybug.

- `edges_*.parquet`: Archivos parquet con datos que representan las relaciones por cada par de extremos en la base de datos. 

## Limitaciones:

- Las bases de datos Ladybug en disco pesan mucho en comparación a los cpg de Joern. Cómo altenativa se pueden conservar almancenados los archivos parquet y por cada conexión cargar en memoria con `IMPORT DATABASE`, aunque esto genera una demora. Se evaluó `icebug-disk`, que lee los parquet sin cargarlos, pero LadybugDB 0.23.1 no soporta relaciones con varios pares de extremos, usa dos archivo CSR `indices_*.parquet` e `indptr_*.parquet` por relación. Para poder usar `icebug-disk` e `icebug-arrow` se necesita cambiar el esquema dejando una unica tabla para nodos, sin embargo, esto empeora la performance.