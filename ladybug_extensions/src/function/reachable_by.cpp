#include "function/reachable_by.hpp"

#include <deque>
#include <array>
#include <atomic>
#include <cstdint>
#include <vector>
#include <memory>
#include <mutex>
#include <optional>
#include <shared_mutex>
#include <string>
#include <unordered_map>
#include <unordered_set>

#include "catalog/catalog.h"
#include "catalog/catalog_entry/node_table_catalog_entry.h"
#include "catalog/catalog_entry/table_catalog_entry.h"
#include "common/exception/binder.h"
#include "common/types/internal_id_util.h"
#include "common/types/types.h"
#include "common/vector/value_vector.h"
#include "extension/extension.h"
#include "function/binary_function_executor.h"
#include "function/scalar_function.h"
#include "graph/graph_entry.h"
#include "graph/on_disk_graph.h"
#include "main/client_context.h"
#include "transaction/transaction.h"

using namespace lbug::common;
using namespace lbug::function;

namespace lbug {
namespace loern_extension {

// Relaciones de flujo de datos para caminos reachable_by 
static constexpr std::array<const char*, 3> FLOW_RELS =  {
    "REACHING_DEF", "ARG_TO_PARAM", "RET_TO_CALL"
};

/*
 * Un camino válido sale de funciones hacia sus llamadores (UP) y después entra
 * en otras (DOWN), nunca al revés. Así no entra por una llamada y sale por otra.
 * El orden importa: una fase menor explora todo lo que explora una mayor.
*/
enum class Phase : uint8_t {
    UP = 0,
    DOWN = 1,
    STOP = 2
};

// Efecto de una arista sobre la fase, visto en la dirección del recorrido
enum class StepKind : uint8_t { INTRA, TO_CALLER, TO_CALLEE, LIVE_AT_EXIT };

/*
 * El tipo de paso depende solo de la relación y de las tablas que conecta, por 
 * eso se resuelve una vez por scan state y no por arista.
*/
struct RelScan {
    std::unique_ptr<graph::NbrScanState> state;
    StepKind kind;
};

using scan_state_map_t = std::unordered_map<table_id_t, std::vector<RelScan>>;

using graph_rel_info_map_t = 
    std::unordered_map<table_id_t, std::vector<graph::GraphRelInfo>>;

/* 
 * Estado de un BFS reanudable desde un source. La misma estructura sirve para 
 * recorrer relaciones FWD o BWD.
*/
struct BfsProgress {
    // Menor fase con la que se alcanzó cada nodo
    internal_id_map_t<Phase> seen;
    std::deque<std::pair<nodeID_t, Phase>> frontier;

    // Un nodo se vuelve a encolar solo si se lo alcanza con una fase menor.
    void visit(const nodeID_t& node, Phase phase) {
        auto [it, inserted] = seen.try_emplace(node, phase);
        if (!inserted) {
            if (it->second <= phase) {
                return;
            }
            it->second = phase;
        }
        if (phase != Phase::STOP) {
            frontier.emplace_back(node, phase);
        }
    }
};

/* 
 * Estado incremental de un BFS. Las consultas que solo leen resultados ya
 * calculados pueden compartir el lock, una expansion necesita acceso exclusivo.
*/
struct SharedSearch {
    std::shared_mutex mutex;
    BfsProgress progress;
    std::atomic<bool> exhausted{false};

    explicit SharedSearch(nodeID_t src) {
        progress.visit(src, Phase::UP);
    }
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

    // Devuelve un puntero no propietario.
    SharedSearch* getOrCreate(const nodeID_t& src, bool backward) {
        auto& cache = backward ? bwdSearches : fwdSearches;
        {
            std::shared_lock readLock{mutex};
            auto it = cache.find(src);
            if (it != cache.end()) {
                return it->second.get();
            }
        }

        std::unique_lock writeLock{mutex};
        auto [it, inserted] = cache.try_emplace(src);
        if (inserted) {
            it->second = std::make_shared<SharedSearch>(src);
        }

        return it->second.get();
    }
};

struct ReachBindData final : public FunctionBindData {
    main::ClientContext* ctx;
    // Se arma una vez en bind, cada copia crea su OnDiskGraph a partir de él.
    graph::NativeGraphEntry graphEntry;
    // Solo una definición que viene de RETURN es el valor devuelto
    table_id_t methodReturnID;
    table_id_t returnID;
    
    // Estado propio de cada copia (no se comparten entre evaluadores/hilos) 
    std::unique_ptr<graph::OnDiskGraph> graph;
    // Índices de metadatos, una entrada por conexión entre tablas
    graph_rel_info_map_t fwdRelInfos;
    graph_rel_info_map_t bwdRelInfos;
    // Scan states por tabla y dirección
    scan_state_map_t fwdScanStates;
    scan_state_map_t bwdScanStates;

    // Cache incremental de BFS, compartida entre las copias de bind data.
    std::shared_ptr<CacheSearch> cacheSearch;
    // Referencias no propietarias a busqueadas ya obtenidos. Son locales
    // a esta copia, asi que no requiren lock.
    internal_id_map_t<SharedSearch*> fwdSearchRefs;
    internal_id_map_t<SharedSearch*> bwdSearchRefs;

    ReachBindData(
        std::vector<LogicalType> params,
        main::ClientContext* ctx,
        graph::NativeGraphEntry entry,
        table_id_t methodReturnID,
        table_id_t returnID,
        std::shared_ptr<CacheSearch> cacheSearch = nullptr
    ):
        FunctionBindData{std::move(params), LogicalType::BOOL()},
        ctx{ctx},
        graphEntry{std::move(entry)},
        methodReturnID{methodReturnID},
        returnID{returnID},
        cacheSearch{cacheSearch ? std::move(cacheSearch)
                               : std::make_shared<CacheSearch>()} {}

    std::unique_ptr<FunctionBindData> copy() const override {
        return std::make_unique<ReachBindData>(
            LogicalType::copy(paramTypes), ctx, graphEntry.copy(), 
            methodReturnID, returnID, cacheSearch
        );
    }

    /*
     * Construye ambos índices recorriendo `NativeGraphEntry` una sola vez.
     * No se utiliza `OnDiskGraph::getRelInfos()` porque ese método filtra
     * únicamente por `srcTableID`. La información de cada conexión está
     * disponible en `RelGroupCatalogEntry::getRelEntryInfos()`.
    */
    void initRelInfoIndexes() {
        if (!fwdRelInfos.empty() || !bwdRelInfos.empty()) {
            return;
        }

        const auto nodeTableIDs = graphEntry.getNodeTableIDs();
        const std::unordered_set<table_id_t> nodeTables{
            nodeTableIDs.begin(), nodeTableIDs.end()
        };

        for (const auto& relInfo : graphEntry.relInfos) {
            auto* relGroup =
                relInfo.entry->ptrCast<catalog::RelGroupCatalogEntry>();

            for (const auto& entryInfo : relGroup->getRelEntryInfos()) {
                const auto srcTableID = entryInfo.nodePair.srcTableID;
                const auto dstTableID = entryInfo.nodePair.dstTableID;

                if (!nodeTables.contains(srcTableID) ||
                    !nodeTables.contains(dstTableID)) {
                    continue;
                }

                graph::GraphRelInfo info{
                    srcTableID,
                    dstTableID,
                    relInfo.entry,
                    entryInfo.oid
                };
                fwdRelInfos[srcTableID].push_back(info);
                bwdRelInfos[dstTableID].push_back(info);
            }
        }
    }

    void initGraph() {
        if (graph == nullptr) {
            graph = std::make_unique<graph::OnDiskGraph>(ctx, graphEntry.copy());
            initRelInfoIndexes();
        }
    }

    StepKind kindOf(const graph::GraphRelInfo& info, bool backward) const {
        const auto& rel = info.relGroupEntry->getName();
        if (rel == "ARG_TO_PARAM") {
            return backward ? StepKind::TO_CALLER : StepKind::TO_CALLEE;
        }
        if (rel == "RET_TO_CALL") {
            return backward ? StepKind::TO_CALLEE : StepKind::TO_CALLER;
        }
        // REACHING_DEF: a METHOD_RETURN llega toda definición viva al salir
        const bool isLiveAtExit = 
            info.dstTableID == methodReturnID && info.srcTableID != returnID;
        return isLiveAtExit ? StepKind::LIVE_AT_EXIT : StepKind::INTRA;
    }

    /*
     * Fase después de un paso, o nullopt si no se puede dar desde `phase`.
     * LIVE_AT_EXIT no es el valor devuelto: hacia adelante es un resultado que
     * no sale a los llamadores, hacia atrás solo vale si METHOD_RETURN es el 
     * nodo inicial, el único que está en UP.
    */
    static std::optional<Phase> nextPhase(Phase phase, StepKind kind, bool backward) {
        switch (kind) {
        case StepKind::TO_CALLEE:
            return Phase::DOWN;

        case StepKind::TO_CALLER:
            return phase == Phase::UP ? std::optional{phase} : std::nullopt;
        
        case StepKind::LIVE_AT_EXIT:
            if (!backward) {
                return Phase::STOP;
            }
            return phase == Phase::UP ? std::optional{phase} : std::nullopt;
        
        default:
            return phase;
        }
    }

    // Scan states para cada tabla en la dirección solicitada.
    auto& statesFor(table_id_t tableID, bool backward) {
        auto& stateCache = backward ? bwdScanStates : fwdScanStates;
        auto& relInfoIndex = backward ? bwdRelInfos : fwdRelInfos;

        auto it = stateCache.find(tableID);
        if (it != stateCache.end()) {
            return it->second;
        }

        auto& states = stateCache[tableID];
        auto relIt = relInfoIndex.find(tableID);
        if (relIt == relInfoIndex.end()) {
            return states;
        }

        states.reserve(relIt->second.size());
        for (const auto& info: relIt->second) {
            // En FWD los vecinos están en dstTableID, en BWD srcTableID
            const auto nbrTableID = 
                backward ? info.srcTableID : info.dstTableID;
            
            auto state = graph->prepareRelScan(
                *info.relGroupEntry,
                info.relTableID,
                nbrTableID,
                std::vector<std::string>{}
            );
            states.push_back({std::move(state), kindOf(info, backward)});
        }
        return states;
    }

    /**
     * Obtiene la referencia local. Solo el primer acceso de cada `src` en 
     * esta copia necesita consultar `cacheSearch`.
    */
    SharedSearch* searchFor(const nodeID_t& src, bool backward) {
        auto& refs = backward ? bwdSearchRefs : fwdSearchRefs;
        
        auto it = refs.find(src);
        if (it != refs.end()) {
            return it->second;
        }

        auto* search = cacheSearch->getOrCreate(src, backward);
        refs.emplace(src, search);
        return search;
    }

    /*
     * Continua el BFS de `search` hasta encontrar `dst` o agotar `frontier`,
     * conservando el avance parcial para consultas posteriores.
    */
    bool bfs(SharedSearch& search, const nodeID_t& dst, bool backward) {
        // Estado propio de esta copia, no necesita ir en la sección critica
        initGraph();
        
        std::unique_lock<std::shared_mutex> searchWriteLock{search.mutex};
        
        auto& seen = search.progress.seen;
        auto& frontier = search.progress.frontier;
        // Otro worker pudo haber avanzado o agotado el BFS mientras esperabamos
        if (seen.contains(dst)) {
            return true;
        }
        if (search.exhausted.load(std::memory_order_acquire)) {
            return false;
        }

        while (!frontier.empty()) {
            const auto [node, phase] = frontier.front();
            frontier.pop_front();

            for (auto& [scanState, kind] : statesFor(node.tableID, backward)) {
                const auto next = nextPhase(phase, kind, backward);
                if (!next) {
                    continue;
                }
                auto edges = backward
                    ? graph->scanBwd(node, *scanState)
                    : graph->scanFwd(node, *scanState);

                for (auto chunk : edges) {
                    chunk.forEach([&](auto nbrs, auto /*props*/, auto i) {
                        search.progress.visit(nbrs[i], *next);
                    });
                }
            }

            if (seen.contains(dst)) {
                return true;
            }
        }
        search.exhausted.store(true, std::memory_order_release);
        return false;
    }

    /*
     * Calcula si `src` alcanza a `dst` por relaciones de flujo de datos
     * salientes (o entrantes con `backward`). Los resultados ya conocidos se
     * resuelven sin expandir.
    */
    bool reaches(
        const nodeID_t& src, const nodeID_t& dst, 
        bool backward = false
    ) {
        auto* search = searchFor(src, backward);
        // BFS agotado, como seen es inmutable se consulta sin lock
        if (search->exhausted.load(std::memory_order_acquire)) {
            return search->progress.seen.contains(dst);
        }
        // Para resultados positivos encontrados antes de agotar el BFS
        {
            std::shared_lock<std::shared_mutex> searchReadLock{search->mutex};

            if (search->progress.seen.contains(dst)) {
                return true;
            }
            if (search->exhausted.load(std::memory_order_acquire)) {
                return false;
            }
        }
        return bfs(*search, dst, backward);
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
        result = bd->reaches(src, sink, false);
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
        result = bd->reaches(sink, src, true);
    }
};

struct ReachWrapper {
    template<typename L, typename R, typename RES, typename OP>
    static void operation(
        L& left, R& right, RES& result, 
        ValueVector*, ValueVector*, ValueVector*,
        uint64_t, void* dataPtr
    ) {
        OP::operation(left, right, result, dataPtr);
    }

    // Variante usada por `BinaryFunctionExecutor::select`
    template<typename L, typename R, typename OP>
    static void operation(
        L& left, R& right, uint8_t& result, 
        ValueVector*, ValueVector*,
        void* dataPtr
    ) {
        OP::operation(left, right, result, dataPtr);
    }
};

static std::unique_ptr<FunctionBindData> bindFunc(
    const ScalarBindFuncInput& input
) {
    auto* ctx = input.context;
    auto catalog = catalog::Catalog::Get(*ctx);
    auto tx = transaction::Transaction::Get(*ctx);

    std::vector<catalog::TableCatalogEntry*> nodes{}, rels{};
    for (auto* entry: catalog->getNodeTableEntries(tx, false)) {
        nodes.push_back(entry);
    }
    for (auto* name : FLOW_RELS) {
        if (catalog->containsTable(tx, name)) {
            rels.push_back(catalog->getTableCatalogEntry(tx, name));
        }
    }
    if (rels.empty()) {
        throw BinderException(
            "reachable_by. No existe ninguna de las tablas "
            "REACHING_DEF, ARG_TO_PARAM, RET_TO_CALL"
        );
    }

    auto nodeTableID = [&](const char* name) {
        if (!catalog->containsTable(tx, name)) {
            throw BinderException(
                std::string{"reachable_by. No existe la tabla de nodos "} + name
            );
        }
        return catalog->getTableCatalogEntry(tx, name)->getTableID();
    };

    std::vector<LogicalType> params;
    for (auto& arg: input.arguments) {
        params.push_back(arg->getDataType().copy());
    }

    return std::make_unique<ReachBindData>(
        std::move(params), 
        ctx, 
        graph::NativeGraphEntry(nodes, rels),
        nodeTableID("METHOD_RETURN"), 
        nodeTableID("RETURN")
    );
}

static inline ValueVector& getIdVector(const std::shared_ptr<ValueVector>& vec) {
    if (vec->dataType.getLogicalTypeID() == LogicalTypeID::NODE) {
        auto idx = StructType::getFieldIdx(vec->dataType, InternalKeyword::ID);
        return *StructVector::getFieldVector(vec.get(), idx);
    }
    return *vec;
}

template<typename OP>
static void execFunc(
    const std::vector<std::shared_ptr<ValueVector>>& params,
    const std::vector<SelectionVector*>& sel, 
    ValueVector& result, 
    SelectionVector* resultSel,
    void* dataPtr
) {
    BinaryFunctionExecutor::executeSwitch
    <nodeID_t, nodeID_t, uint8_t, OP, ReachWrapper>(
        getIdVector(params[0]), sel[0], 
        getIdVector(params[1]), sel[1], 
        result, resultSel,
        dataPtr
    );
}

template<typename OP>
static bool selectFunc(
    const std::vector<std::shared_ptr<ValueVector>>& params, 
    SelectionVector& selVector,
    void* dataPtr
) {
    return BinaryFunctionExecutor::select
        <nodeID_t, nodeID_t, OP, ReachWrapper>(
            getIdVector(params[0]), 
            getIdVector(params[1]), 
            selVector, 
            dataPtr
    );
}

template<typename OP>
static function_set makeFunctionSet(const std::string& name) {
    function_set set;

    auto func_nodes = std::make_unique<ScalarFunction>(
        name,
        std::vector<LogicalTypeID>{LogicalTypeID::NODE, LogicalTypeID::NODE},
        LogicalTypeID::BOOL, 
        execFunc<OP>, 
        selectFunc<OP>
    );
    func_nodes->bindFunc = bindFunc;
    set.push_back(std::move(func_nodes));

    auto func_ids = std::make_unique<ScalarFunction>(
        name,
        std::vector<LogicalTypeID>{
            LogicalTypeID::INTERNAL_ID, LogicalTypeID::INTERNAL_ID
        },
        LogicalTypeID::BOOL,
        execFunc<OP>,
        selectFunc<OP>
    );
    func_ids->bindFunc = bindFunc;
    set.push_back(std::move(func_ids));

    return set;
}

function_set ReachableByFunction::getFunctionSet() {
    return makeFunctionSet<ReachOpFwd>(name);
}

function_set ReachableByBwdFunction::getFunctionSet() {
    return makeFunctionSet<ReachOpBwd>(name);
}

} // namespace loern_extension
} // namespace lbug