#include "main/loern_extension.hpp"
#include "function/call_nodes.hpp"
#include "function/reachable_by.hpp"

#include "main/client_context.h"

namespace lbug {
namespace loern_extension {

using namespace extension;

void LoernExtension::load(main::ClientContext* context) {
    auto& db = *context->getDatabase();
    // Funciones sobre `NODE_CALL`s
    ExtensionUtils::addScalarFunc<IsArithmeticFunction>(db);
    ExtensionUtils::addScalarFunc<IsAssignmentFunction>(db);
    ExtensionUtils::addScalarFunc<IsArrayAccessFunction>(db);
    ExtensionUtils::addScalarFunc<IsFieldAccessFunction>(db);

    // Funciones tipo `reachableBy`
    ExtensionUtils::addScalarFunc<ReachableByFunction>(db);
    ExtensionUtils::addScalarFuncAlias<ReachableByFwdFunction>(db);
    ExtensionUtils::addScalarFunc<ReachableByBwdFunction>(db); 
}

} // namespace loern_extension
} // namespace lbug

extern "C" {

LBUG_API void init(lbug::main::ClientContext* context) {
    lbug::loern_extension::LoernExtension::load(context);
}

LBUG_API const char* name() {
    return lbug::loern_extension::LoernExtension::EXTENSION_NAME;
}

}