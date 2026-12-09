# **Comparaciones de performance entre Joern y Loern**

## **Metodología**

Las comparaciones entre Joern, Ladybug y las diferentes versiones de Loern se realizaron utilizando `profile_queries` para medir la eficiencia entre queries equivalentes Ladybug/Loern y Joern. Unicamente se tómo en consideración el tiempo de 5 ejecuciones medidas con una de warmup previa. Para la escalabilidad de la extension se utilizo el promedio de las mediciones y se calcularon los siguientes valores:

</br>

```math
\begin{align*}

&\text{Speedup (S): } \; T_1 /T_N \\
&\text{Eficiencia: } S/N \\
&\text{Fracción paralelizable (f): } \frac{1/S - 1}{1/N - 1} \\
&\text{Límite teorico: } \frac{1}{1 - f} \\ \\
& T_1 : \text{ tiempo para un thread } \\
& T_N: \text{ tiempo para $N$ threads } \\
& N: \text{ número de threads } 

\end{align*}
```

### **Queries**

Para las mediciones se utilizo una query con `reachableBy` en Joern, la cuál es una función que determina la alcanzabilidad por medio un camino de relaciones de flujo de datos entre dos nodos.

**Joern:**

```scala
({
    def source = cpg.call.methodFullName("getenv")
    def sink = cpg.call.methodFullName("strcpy").argument(2)
    sink.reachableBy(source).l
}).l
```

Utilizando `cpg2ladybug`, que además de crear un base de datos ladybug, materializa las relaciones de flujo de datos intra-procedurales `ARG_TO_PARAM` y `RET_TO_CALL`. La alcanzabilidad puede especificarse sin la necesidad de una extensión utilizando una clasula `WHERE` de la forma:

```cypher
WHERE EXISTS {
  MATCH (source)-[:REACHING_DEF|:ARG_TO_PARAM|:RET_TO_CALL SHORTEST*]->(sink)
}
```

Entonces la query Joern puede escribirse cómo:

**Ladybug:**

```cypher
MATCH (src:CALL_NODE)
WHERE src.METHOD_FULL_NAME = "getenv"

MATCH (sink:CALL_NODE)-[:ARGUMENT]->(sinkArg {ARGUMENT_INDEX: 2})
WHERE
  sink.METHOD_FULL_NAME = "strcpy" AND
  EXISTS {
    MATCH (src)-[:REACHING_DEF|:ARG_TO_PARAM|:RET_TO_CALL SHORTEST*]->(sink)
  }

RETURN DISTINCT src;
```

La extensión Loern reemplaza la clasula `WHERE` anterior por una función escalar reachable_by que recibe dos nodos (`NODE`) o ids de nodos (`INTERNAL_ID`) y retorna `BOOL` si existe un camino de las relaciones anteriores.

Así las clasulas `WHERE` anteriores pueden cambiarse por:

```cypher
WHERE reachable_by(src, sink)     // ó reachable_by_fwd para recorridos forward
WHERE reachable_by_bwd(sink, src) // para recorridos backward
```

**Loern:**

```cypher
MATCH (src:CALL_NODE)
WHERE src.METHOD_FULL_NAME = "getenv"

MATCH (sink:CALL_NODE)-[:ARGUMENT]->(sinkArg {ARGUMENT_INDEX: 2})
WHERE
  sink.METHOD_FULL_NAME = "strcpy" AND
  reachable_by(src, sinkArg)

RETURN DISTINCT src;
```

### **Generador de código C**

El pantron de vulnerabilidad que detectan las queries anteriores puede escribirse utilizando un L-Sistema con una regla de producción que expanda el grafo de llamadas a funciones de la siguiente forma

**1º iteración:**

![alt text](images/CodeGen_example.png)

**2º iteración:**

![alt text](images/CodeGen_example2.png)

La idea es realizar las comparaciones de performance con Joern utilizando el generador para probar tamaños de archivos y recorridos intra-procedurales (IPA) exponencialmente más grandes con cada iteración/expansión. La semilla para replicar la vulnerabilidad sería:

```c
char *source() {
    char *src = getenv("HOME");
    return src;
}

char *sink(char *s) {
    char buf[16];
    strcpy(buf, s);
    return s;
}

char *flow_int() {
    return sink(source());
}

char *flow() { return flow_int(); }
```

## **Joern vs Ladybug baseline**

![alt text](images/Joern_vs_Ladybug_baseline.png)

## **Backward vs Forward**

Cómo el cono de relaciones entrantes es mucho más grande que el de salientes para los caminos de flujo de datos en este grafo en particular, los recorridos que exploren relaciones entrantes desde `sink`, es decir, caminons backwards, deberían ser más rápidos que los forward.

Resulta que la clasula anterior que aplicabamos generaba una alternativa mixta entre recorridos backward y forward. Para explorar en un solo sentido debe usarse un `HINT` de la siguiente manera:

```cypher
WHERE EXISTS {
  MATCH (src)-[r:REACHING_DEF|RET_TO_CALL|ARG_TO_PARAM* SHORTEST]->(sinkArg)
  HINT (src JOIN r) JOIN sinkArg
} // para recorridos forward

WHERE EXISTS {
  MATCH (src)-[r:REACHING_DEF|RET_TO_CALL|ARG_TO_PARAM* SHORTEST]->(sinkArg)
  HINT src JOIN (r JOIN sinkArg)
} // para recorridos backward
```

![alt text](images/Ladybug_bwd_vs_fwd.png)

### **Primera versión Loern:**

La primera versión incluye una estructura local a cada thread que permite reanudar la expansión de los recorridos BFS para nodos origen que todavía no agotaron los nodos por explorar.

```cpp
/*
 * Estado de un BFS reanudable desde un source. La misma estructura sirve para
 * recorrer relaciones FWD o BWD.
*/
struct BfsProgress {
    internal_id_set_t seen;
    std::deque<nodeID_t> frontier;
};

struct ReachBindData final : public FunctionBindData {
    ...
    // Cache incremental de BFS local, indexada por el nodo inicial
    internal_id_map_t<BfsProgress> fwdSearches;
    internal_id_map_t<BfsProgress> bwdSearches;
    ...

    /*
     * Calcula si un nodo `src` alcanza a otro `dst` por medio de un camino
     * de relaciones de flujo de datos entrantes o salientes. Exapande el BFS
     * solo hasta encontrar dst, conservando el estado parcial intermedio para
     * consultas posteriores desde el mismo src
    */
    bool bfs(const nodeID_t& src, const nodeID_t& dst, bool backward = false) {
        ...
    }
};

struct ReachOpFwd {
    static void operation(
        nodeID_t& src,
        nodeID_t& sink,
        uint8_t& result,
        void* dataPtr
    ) {
        auto* bd = static_cast<ReachBindData*>(dataPtr);
        result = bd->bfs(src, sink, false);
    }
};

struct ReachOpBwd {
    static void operation(
        nodeID_t& sink,
        nodeID_t& src,
        uint8_t& result,
        void* dataPtr
    ) {
        auto* bd = static_cast<ReachBindData*>(dataPtr);
        result = bd->bfs(sink, src, true);
    }
};
```

![alt text](images/Loernv1_bwd_vs_fwd.png)

#### **Problema con recorridos backward:**

Al menos para este caso en particular, como la cantidad de relaciones entrantes es mucho menor que la cantidad de relaciones salientes, los recorridos backward deberían ser más rápidos. Lo que ocurre es que, pese a lo anterior, como el trabajo entre workers particiona de acuerdo a los nodos `src` en lugar de `sink`, para n = 10 expansiones la extensión recibe por thread 1024 nodos `sink`, de tal modo que cada evaluación repite caminos.

Esto afecta negativamente a la escalabilidad de recorridos backward.

![alt text](images/Loernv1_bwd_vs_fwd_threads.png)

*Escalabilidad caso forward:*

| Hilos | Tiempo (ms)  |	Speedup  | Eficiencia |	Paralelización (f) | Límite Teórico
|-----|--------------|-----------|------------|--------------------|-------
|1 | 	625.867 | 	1.0000x | 	100.00% | 	1.0000 | 	1.0000x
|2 | 	427.269 | 	1.4648x | 	73.24% | 	0.6346 | 	2.7370x
|3 | 	334.214 | 	1.8727x | 	62.42% | 	0.6990 | 	3.3222x
|4 | 	319.287 |	1.9602x | 	49.01% | 	0.6531 | 	2.8829x
|5 | 	272.213 | 	2.2992x | 	45.98% | 	0.7063 | 	3.4052x
|6 | 	307.580 | 	2.0348x | 	33.91% | 	0.6103 | 	2.5658x
|7 | 	279.238 | 	2.2413x | 	32.02% | 	0.6461 | 	2.8260x
|8 | 	276.040 | 	2.2673x | 	28.34% | 	0.6388 | 	2.7685x

*Esclabilidad caso backward:*

| Hilos | Tiempo (ms)  |	Speedup  | Eficiencia |	Paralelización (f) | Límite Teórico
|-----|--------------|-----------|------------|--------------------|-------
|1 | 	345.839 | 	1.0000x | 	100.00% |	1.0000 | 	1.0000x
|2 | 	270.841 | 	1.2769x | 	63.85% | 	0.4337 | 	1.7659x
|3 | 	270.856 | 	1.2768x | 	42.56% | 	0.3252 | 	1.4820x
|4 | 	270.657 | 	1.2778x | 	31.94% | 	0.2899 | 	1.4082x
|5 | 	308.208 | 	1.1221x | 	22.44% | 	0.1360 | 	1.1574x
|6 |	308.157 | 	1.1223x | 	18.70% | 	0.1307 | 	1.1504x
|7 | 	318.455 | 	1.0860x | 	15.51% | 	0.0924 | 	1.1018x
|8 | 	324.323 | 	1.0663x | 	13.33% | 	0.0711 | 	1.0765x

### **Segunda versión:**

La segunda versión incluye una estrucuta compartida que permite el uso de información del progroso de BFS entre threads, como una forma de reducir el impacto del planificador y optimizador de Ladybug. La idea es evitar expansiones repetidas y mantener la sección critica lo más pequeña posible, para así obtener mejores resultados de los recorridos backward.

```cpp
/*
 * Estado incremental de un BFS. Las consultas que solo leen resultados ya
 * calculados pueden compartir el lock, una expansion necesita acceso exclusivo.
*/
struct SharedSearch {
    std::shared_mutex mutex;
    BfsProgress progress;
    std::atomic<bool> exhausted{false};
    ...
};

/*
 * Registro de busquedas compartido por las copias de `ReachBindData`.
 * Las lecturas concurrentes no se bloquean entre si, el lock exclusivo se
 * usa solo para insertar un nodo `src` nuevo.
*/
struct CacheSearch {
    std::shared_mutex mutex;
    internal_id_map_t<std::shared_ptr<SharedSearch>> fwdSearches;
    internal_id_map_t<std::shared_ptr<SharedSearch>> bwdSearches;
    ...
};

struct ReachBindData final : public FunctionBindData {
    ...
    // Cache incremental de BFS, compartida entre las copias de bind data.
    std::shared_ptr<CacheSearch> cacheSearch;
    // Referencias no propietarias a busqueadas ya obtenidos. Son locales
    // a esta copia, asi que no requiren lock.
    internal_id_map_t<SharedSearch*> fwdSearchRefs;
    internal_id_map_t<SharedSearch*> bwdSearchRefs;
    ...
};
```

![alt text](images/Loernv2_bwd_vs_fwd.png)

![alt text](images/Loernv2_bwd_vs_fwd_threads.png)

*Escalabilidad caso forward:*

| Hilos | Tiempo (ms)  |	Speedup  | Eficiencia |	Paralelización (f) | Límite Teórico
|-----|--------------|-----------|------------|--------------------|-------
|1 	  | 671.212 	 | 1.0000x 	 | 100.00% 	  | 1.0000 	           | 1.0000x
|2 	  | 403.225 	 | 1.6646x 	 | 83.23% 	  | 0.7985 	           | 4.9632x
|3 	  | 324.139 	 | 2.0708x 	 | 69.03% 	  | 0.7756 	           | 4.4568x
|4 	  | 316.910 	 | 2.1180x 	 | 52.95% 	  | 0.7038 	           | 3.3762x
|5 	  | 275.472 	 | 2.4366x 	 | 48.73% 	  | 0.7370 	           | 3.8021x
|6 	  | 276.338 	 | 2.4290x 	 | 40.48% 	  | 0.7060 	           | 3.4009x
|7 	  | 276.310 	 | 2.4292x 	 | 34.70% 	  | 0.6864 	           | 3.1888x
|8 	  | 266.250 	 | 2.5210x 	 | 31.51% 	  | 0.6895 	           | 3.2208x

*Esclabilidad caso backward:*

| Hilos | Tiempo (ms)  |	Speedup  | Eficiencia |	Paralelización (f) | Límite Teórico
|-----|--------------|-----------|------------|--------------------|-------
| 1  |	364.420 |	1.0000x |	100.00% |	1.0000 |	1.0000x
| 2  |	253.707 | 	1.4364x | 	71.82%  | 	0.6076 | 	2.5485x
| 3  |	246.558 | 	1.4780x | 	49.27%  | 	0.4851 | 	1.9423x
| 4  |	230.684 |	1.5797x | 	39.49%  | 	0.4893 | 	1.9581x
| 5  |	214.613 | 	1.6980x |  	33.96%  | 	0.5139 | 	2.0570x
| 6  |	205.638 | 	1.7721x | 	29.54%  | 	0.5229 | 	2.0958x
| 7  |	201.472 | 	1.8088x | 	25.84%  | 	0.5217 | 	2.0906x
| 8  |	180.824 | 	2.0153x | 	25.19%  | 	0.5758 | 	2.3572x


![alt text](images/threads_compare.png)

## **Loern final vs Joern**

![alt text](images/Loernv2_vs_Joern.png)

![alt text](images/final_compare.png)