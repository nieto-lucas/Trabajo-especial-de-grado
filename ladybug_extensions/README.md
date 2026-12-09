# Extensión Loern para Ladybug DB:

Este directorio posee archivos para extender Cypher en LadyBug DB, por medio de funciones escritas en C++.

## Organización de la extensión:

```
ladybug_extensions/
├── src/
│   ├── function/
│   │   ├── reachable_by.cpp
│   │   └── call_nodes.cpp
│   ├── include/
│   │   ├── function/
│   │   │   ├── reachable_by.hpp
│   │   │   └── call_nodes.hpp
│   │   └── main/
│   │       └── loern_extension.hpp
│   └── main/
│       └── loern_extension.cpp
│  
├── tests/
│   ├── statements/
│   │   ├── setup_call_nodes_db.cypher
│   │   └── setup_reachability_db.cypher
│   └── test_files/
│       ├── call_nodes.test
│       └── reachable_by.test
│  
├── run_e2e.sh 
└── CMakeLists.txt
```

## ¿ Cómo usar la extensión ? 

### 1) Compilar la extensión:

Desde el directorio actual ejecutar

```bash
cmake -S . build
cmake --build build
```

Esto genera un binario en el subdirectorio `./build/lib` llamado `loern.lbug_extension`

### 2) En una base de datos ya creada ejecutar:

```cypher
LOAD EXTENSION 'ruta/a/este/directorio/build/lib/loern.lbug_extension';
```

Esto debería generar:

| result</br>STRING                                                                           |
|---------------------------------------------------------------------------------------------|
| Extension: ruta/a/este/directorio/build/lib/loern.lbug_extension has been loaded.           |

Las extensiones en LadyBug DB están ligadas al ciclo de vida de la sesión activa, fuera de ella debe volver a cargarse en cada ocasión

## Funciones:

### is_arithmetic:

Función escalar que determina si un nodo es un operador aritmetico. Un ejemplo es de su uso es las clausulas `WHERE`

```cypher
WHERE is_arithmetic(node)
```

- node: nodo llamada a función que se evaluara para saber si el operador es aritmetico. Tipo: `NODE`

Los nodos que recibe `is_arithmetic` deben tener una propiedad `NAME` sino lanza una excepción durante el bind.

### is_assignment:

Función escalar que determina si un nodo es un operador de asiganción. Un ejemplo es de su uso es las clausulas `WHERE`

```cypher
WHERE is_assignment(node)
```

- node: nodo llamada a función que se evaluara para saber si el operador es asignación. Tipo: `NODE`

Los nodos que recibe `is_assignment` deben tener una propiedad `NAME` sino lanza una excepción durante el bind.

### is_array_access:

Función escalar que determina si un nodo es un operador de acceso a array. Un ejemplo es de su uso es las clausulas `WHERE`

```cypher
WHERE is_array_access(node)
```

- node: nodo llamada a función que se evaluara para saber si el operador es acceso a array. Tipo: `NODE`

Los nodos que recibe `is_array_access` deben tener una propiedad `NAME` sino lanza una excepción durante el bind.

### is_field_access:

Función escalar que determina si un nodo es un operador de acceso a atributos. Un ejemplo es de su uso es las clausulas `WHERE`

```cypher
WHERE is_field_access(node)
```

- node: nodo llamada a función que se evaluara para saber si el operador es acceso a atributos. Tipo: `NODE`

Los nodos que recibe `is_field_access` deben tener una propiedad `NAME` sino lanza una excepción durante el bind.

### reachable_by:

Función escalar que determina si un par nodos son alcanzables por un camino de relaciones de flujo de datos salientes 
(camino de relaciones `REACHING_DEF`, `ARG_TO_PARM` o `RET_TO_CALL`)

Busca ser equivalente al metódo `reachableBy` de Joern para queries CPGQL y reemplazar la clasula cypher:

```cypher
WHERE
    id(src)=id(sink)
    OR EXISTS {
        MATCH (src)-[r:REACHING_DEF|ARG_TO_PARAM|RET_TO_CALL *SHORTEST]->(sink)
        HINT (src JOIN r) JOIN sink
    }
```

por el siguiente uso de la función `reachable_by`:

```cypher
WHERE reachable_by(src, sink)
```

También puede recibir ids de nodos:

```cypher
WHERE reachable_by(id(src), id(sink))
```

- src: origen, desde donde parte la busqueda. Tipo: `NODE | INTERNAL_ID`
- sink: destino, frontera donde terminar la busqueda. Tipo `NODE | INTERNAL_ID`

Un alias de `reachable_by` es `reachable_by_fwd`

Si el grafo no tiene relaciones `REACHING_DEF`, `ARG_TO_PARAM` ni `RET_TO_CALL` devuelve una excepción durante el bind.

### reachable_by_bwd:

Función escalar que determina si un par de nodos son alcanzables por un camino de relaciones de flujo de datos entrantes
(camino de relaciones `REACHING_DEF`, `ARG_TO_PARM` o `RET_TO_CALL`)

Busca ser equivalente al metódo `reachableBy` de Joern para queries CPGQL y reemplazar la clasula cypher:

```cypher
WHERE
    id(src)=id(sink)
    OR EXISTS {
        MATCH (src)-[r:REACHING_DEF|ARG_TO_PARAM|RET_TO_CALL *SHORTEST]->(sink)
        HINT src JOIN (r JOIN sink)
    }
```

por el siguiente uso de la función `reachable_by_bwd`:

```cypher
WHERE reachable_by_bwd(sink, src)
```

También puede recibir ids de nodos:

```cypher
WHERE reachable_by_bwd(id(sink), id(src))
```

- sink: origen, desde donde parte la busqueda. Tipo: `NODE | INTERNAL_ID`
- src: destino, frontera donde terminar la busqueda. Tipo `NODE | INTERNAL_ID`

Si el grafo no tiene relaciones `REACHING_DEF`, `ARG_TO_PARAM` ni `RET_TO_CALL` devuelve una excepción durante el bind.

## Tests E2E:

Los tests e2e realizados utilizan el framework para testing de Ladybug DB. Para ejecutarse se necesita copiar los archivos en el directorio de test-build de Ladybug

### 1) Compilar la buid para tests:

En el directorio con la copia de Ladybug ejecutar la siguiente regla:

```bash
make test-build NUM_THREADS=$(nproc)
```

### 2) Compilar la extensión Loern

### 3) Correr `run_e2e`:

En el directorio actual correr los tests utilizando el siguiente script con la ruta 

```bash
./run_e2e ruta/a/ladybug-test-build-dir ruta/a/loern.lbug_extension [all|call_nodes|reachable_by]
```

> *Utilizar `-h` o `--h` para más información sobre opciones de ejecución*

## Detalles de implementación:

Se utilizó la API C++ de Ladybug que provee al usuario una forma de definir funciones. Para explicar la extensión es necesario saber el pipeline de compilación y ejecución de una query en Ladybug.

[images/imagen]

### Tipos de funciones:

La API C++ de Ladybug le provee al usuario una forma de definir funciones. Existen tres tipos principales de funciones:

* Funciones escalares ([scalar_function.h](https://github.com/LadybugDB/ladybug/blob/cd850bd87b835afa1db5a3c3c34d91bc0acd459c/src/include/function/scalar_function.h))
* Funciones de agregación ([aggregate_function.h](https://github.com/LadybugDB/ladybug/blob/cd850bd87b835afa1db5a3c3c34d91bc0acd459c/src/include/function/aggregate_function.h))
* Funciones tabla ([table_function.h](https://github.com/LadybugDB/ladybug/blob/cd850bd87b835afa1db5a3c3c34d91bc0acd459c/src/include/function/table/table_function.h))


|            | Scalar | Aggreation | Table function |
|------------|--------|------------|----------------|
| Entrada    | Valores | Conjunto de valores | Argumentos |
| Salida     | Un valor por entrada | Un resultado por grupo | Conjunto de filas |
| Estado acumulado  | No estándar | Sí | Depende de la implementación |
| Estado por thread | Bind data | Estado de agregación | Local state |
| Estado compartido | No estándar | No estándar | Shared state |
| ¿ Puede generar filas nuevas ? | No | No, reduce filas | Sí |
| Uso principal | Expresiones | Agrupación y reducción | Fuentes de datos |

</br>

Para implementar `reachableBy` de Joern y los demás predicados sobre nodos de un CPG, se utilizaron funciones escalares. La API proporciona distintos tipos de mecanismos de ejecución para este tipo de funciones, los utilizados son:

* `UnaryFunctionExecutor::executeSwitch`: permite evaluar una operación unaria sobre los valores de entrada y escribir los resultados en un vector.
* `BinaryFunctionExecutor::executeSwitch`: realiza una operación binaria y materializa sus resultados en un vector.
* `BinaryFunctionExecutor::select`: permite evaluar directamente un predicado binario como filtro, evitando materializar un vector de booleanos.

Estos mecanismos reciben un tipo que representa la operación a ejecutar y esperan que se proporcione un metódo estático `operation`, que defina la semántica de la misma.

### Acceso al grafo:

Para la alcanzabilidad, el recorrido del grafo requiere información adicional que no está disponible únicamente en los argumentos. Por eso se utiliza una estructura `ReachBindData` que hereda de `FunctionBindData` y almacena los datos necesarios para acceder al grafo y administrar las busquedas.

`ReachBindData` utiliza información obtenida durante el bind de la consulta para construir una representación del grafo y detectar errores antes de. En particular, intervienen dos estructuras:

* `graph::NativeGraphEntry`: descripción del grafo a nivel de tablas, que contiene la información necesaria para acceder a los nodos y las relaciones.
* `graph::OnDiskGraph`: proporciona los mecanismos de acceso a los datos del grafo durante la ejecución. 

Sin embargo, como `graph::OnDiskGraph` no es thread-safe ([graph.h:123](https://github.com/LadybugDB/ladybug/blob/c742715501cfa89f1190c7898a1b03554bc5f7cd/src/include/graph/graph.h#L123)), cada worker necesita disponer de su propia instancia para realizar los recorridos de manera independiente.

Por otro lado, los predicados definidos en [call_nodes.hpp](src/include/function/call_nodes.hpp) solamente necesitan información disponible en sus argumentos. Por lo tanto, no requieren inicializar una estructura de acceso al grafo ni utilizar datos adicionales mediante `dataPtr`.

### Optimizaciones:

Una primera optimización consiste en evitar repetir recorridos BFS cuando distintas evaluaciones comparten el mismo nodo de origen. Para esto se implementó una estructura auxiliar `BfsProgress`, que permite conservar el progreso de una búsqueda y reutilizarlo cuando se consulta un destino diferente. La idea es que, si un recorrido ya exploró una parte del grafo, una consulta posterior pueda continuar desde ese progreso en lugar de comenzar nuevamente desde el nodo de origen.

La implementación también utiliza una caché compartida (`CacheSearch`) para conservar información de búsquedas y permitir su reutilización entre distintas evaluaciones. La idea es separar el estado necesario para ejecutar un recorrido del estado que puede reutilizarse globalmente:

* Cada worker mantiene sus propias estructuras de acceso al grafo y estados de lectura.
* La información de alcanzabilidad reutilizable se conserva en una estructura compartida.
* Las búsquedas pueden consultar esa información antes de realizar nuevas expansiones.

La idea es consultar la información de alcanzabilidad compartida antes de realizar nuevas expansiones para evitar recorridos redundantes sin compartir directamente estructuras que no son thread-safe. La distribución de las estructuras utilizadas es la siguiente:

| Estado | Compartido | Por thread |
|---|:---:|:---:|
| `NativeGraphEntry` | | ✓ |
| `OnDiskGraph` | | ✓ |
| `fwdRelInfos` / `bwdRelInfos` | ✓ | |
| `fwdScanStates` / `bwdScanStates` | | ✓ |
| `CacheSearch` | ✓ | |
| `fwdSearchRefs` / `bwdSearchRefs` | | ✓ |

### Limitaciones:

- En el archivo [join_hash_table.cpp](https://github.com/LadybugDB/ladybug/blob/main/src/processor/operator/hash_join/join_hash_table.cpp), se especifica un comportamiento donde se descartan resultados luego de un `HASH_JOIN_PROBE` si alguno de los valores utilizados cómo calve es `NULL`. El problema aparece cuando una query utiliza una correlación dentro de un `EXISTS`. En ese contexto, los nodos pueden representan utilizando todas sus propiedades como claves, en lugar de solo usar solo indentificadores internos (`._ID`) y etiquetas (`._LABEL`). 

    Como consecuencia, si uno de los nodos tiene alguna propiedad con valor NULL, las funciones `reachable_by` y `reachable_by_bwd` pueden provocar que la queries no generen filas aunque exista un camino entre los nodos. Para tratar esto, se ofrecen versiones de la funciones que admiten argumentos de tipo `INTERNAL_ID`, esto funciona pues `id` no es una función escalar que reescribe un nodo por su propiedad `._ID` durante el bind.

    Esto puede verse si se usa `cpg2ladybug` con un cpg Joern del archivo [free_field_no_reassign.c](../cypher_analysis/joern_schema/free_field_no_reassign/free_field_no_reassign.c)

    **Bug:**
    ```cypher
    MATCH (fa:CALL_NODE {id: 30064771073})    
    WHERE EXISTS {
        MATCH (m:METHOD)-[:CONTAINS]->(fa),
            (m)-[:AST]->(mr:METHOD_RETURN)
        WHERE reachable_by(fa, mr)
    }
    RETURN fa.id;
    ```
    | fa.id</br>INT64|
    |-------------|
    |             |
    ---

    **Fix:**
    ```cypher
    MATCH (fa:CALL_NODE {id: 30064771073})    
    WHERE EXISTS {
        MATCH (m:METHOD)-[:CONTAINS]->(fa),
            (m)-[:AST]->(mr:METHOD_RETURN)
        WHERE reachable_by(id(fa), id(mr))
    }
    RETURN fa.id;
    ```
    | fa.id</br>INT64|
    |-------------|
    | 30064771073 |


- Dependiendo del plan de ejecución, una consulta puede distribuir entre distintos workers las combinaciones de nodos que deben evaluarse. Si varios workers reciben evaluaciones relacionadas con un mismo nodo de origen, pueden terminar repitiendo expansiones que otro worker/thread ya realizó. Esto puede perjudicar especialmente a un sentido de recorrido cuando el plan de ejecución distribuye sus nodos de inicio de manera poco favorable para la reutilización de resultados. 

    El problema no esta necesariamente en el algoritmo BFS, sino en la relación entre la partición de trabajo realizada por el motor y la posibilidad de reutilizar el progreso de las búsquedas. Por ese motivo, se incorporó una cache compartida que permitiera aprovechar el trabajo entre workers/threads.

- Actualmente, no existe una versión generica de `UnaryFunctionExecutor::select` que funcione cómo ruta rápida de ejecución para filtros de predicados, en su lugar se utiliza `UnaryFunctionExecutor::executeSwitch` para casos donde no es necesario materializar los resultados.

- Las funciones escalares siguen la semántica de valores `NULL` de Cypher y Ladybug. Cuándo un argumento o propiedad necesaria para evaluar el predicado es `NULL`, el resultado será `NULL` en lugar de `False`, con la excepción de los operadores `IS NULL` e `IS NOT NULL` que reciben un tratamiento especial. Esto no afecta a los filtros `WHERE`, pero si se necesita que el resultado sea explicitamente `False` ante un valor `NULL`, se puede utilizar `coalesce` de la siguiente forma:

    ```cypher
    RETURN coalesce(is_arithmetic(n), false);
    ```