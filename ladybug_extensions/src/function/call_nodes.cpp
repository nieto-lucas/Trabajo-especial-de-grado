#include "function/call_nodes.hpp"

#include <array>
#include <string>
#include <string_view>
#include <vector>

#include "common/api.h"
#include "common/exception/binder.h"
#include "common/types/string_t.h"
#include "common/vector/value_vector.h"
#include "function/scalar_function.h"
#include "function/unary_function_executor.h"

using namespace lbug::common;
using namespace lbug::function;

namespace lbug {
namespace loern_extension {

static constexpr const char* PROPERTY = "NAME";

static constexpr std::array<std::string_view, 10> ASSIGNMENT_AND_ARITHMETIC = {
    "<operator>.assignmentDivision",
    "<operator>.assignmentExponentiation",
    "<operator>.assignmentPlus",
    "<operator>.assignmentMinus",
    "<operator>.assignmentModulo",
    "<operator>.assignmentMultiplication",
    "<operator>.preIncrement",
    "<operator>.preDecrement",
    "<operator>.postIncrement",
    "<operator>.postDecrement"
};

// Todos los operadores de asignación.
static constexpr std::array<std::string_view, 7> ASSIGNMENT_BASE = {
    "<operator>.assignment",
    "<operator>.assignmentOr",
    "<operator>.assignmentAnd",
    "<operator>.assignmentXor",
    "<operator>.assignmentArithmeticShiftRight",
    "<operator>.assignmentLogicalShiftRight",
    "<operator>.assignmentShiftLeft"
};

// Todos los operadores aritméticos.
static constexpr std::array<std::string_view, 6> ARITHMETIC_BASE = {
    "<operator>.addition",
    "<operator>.subtraction",
    "<operator>.division",
    "<operator>.multiplication",
    "<operator>.exponentiation",
    "<operator>.modulo"
};

// Operadores de acceso a arrays.
static constexpr std::array<std::string_view, 4> ARRAY_ACCESS_OPERATORS = {
    "<operator>.computedMemberAccess",
    "<operator>.indirectComputedMemberAccess",
    "<operator>.indexAccess",
    "<operator>.indirectIndexAccess"
};

// Operadores de acceso a campos.
static constexpr std::array<std::string_view, 2> FIELD_ACCESS_OPERATORS = {
    "<operator>.fieldAccess",
    "<operator>.indirectFieldAccess"
};

template <size_t N>
static bool isOperator(
    std::string_view name,
    const std::array<std::string_view, N>& operators
) noexcept {
    for (const auto op : operators) {
        if (name == op) {
            return true;
        }
    }
    return false;
}

struct ArithmeticSet {
    static bool contains(std::string_view name) {
        return isOperator(name, ARITHMETIC_BASE) || 
               isOperator(name, ASSIGNMENT_AND_ARITHMETIC);
    }
};

struct AssignmentSet {
    static bool contains(std::string_view name) {
        return isOperator(name, ASSIGNMENT_BASE) || 
               isOperator(name, ASSIGNMENT_AND_ARITHMETIC);
    }
};

struct ArrayAccessSet {
    static bool contains(std::string_view name) {
        return isOperator(name, ARRAY_ACCESS_OPERATORS);
    }
};

struct FieldAccessSet {
    static bool contains(std::string_view name) {
        return isOperator(name, FIELD_ACCESS_OPERATORS);
    }
};

template<typename OperatorSet>
struct IsOperatorOp {
    static void operation(string_t& input, bool& result) {
        const auto name = input.getAsStringView();
        result = OperatorSet::contains(name);
    }
};

// Valida en tiempo de bind que el nodo tenga la propiedad NAME.
static std::unique_ptr<FunctionBindData> bindFunc(
    const ScalarBindFuncInput& input
) {
    const auto& nodeType = input.arguments[0]->getDataType();
    
    auto idx = StructType::getFieldIdx(nodeType, PROPERTY);
    if (idx == INVALID_STRUCT_FIELD_IDX) {
        throw BinderException(
            std::string("requiere un nodo con propiedad ") + 
            PROPERTY
        );
    }
    std::vector<LogicalType> paramTypes;
    paramTypes.push_back(nodeType.copy());
    
    return std::make_unique<FunctionBindData>(
        std::move(paramTypes), 
        LogicalType::BOOL()
    );
}

template<typename OperatorSet>
static void execFunc(
    const std::vector<std::shared_ptr<ValueVector>>& params,
    const std::vector<SelectionVector*>& paramSelVectors, 
    ValueVector& result,
    SelectionVector* resultSelVector, 
    void* /*dataPtr*/
) {
    auto idx = StructType::getFieldIdx(params[0]->dataType, PROPERTY);
    auto nameVector = StructVector::getFieldVector(params[0].get(), idx);
    
    UnaryFunctionExecutor::execute
    <string_t, bool, IsOperatorOp<OperatorSet>>(
        *nameVector,
        paramSelVectors[0],
        result, 
        resultSelVector
    );
}

template<typename OperatorSet>
static function_set makeFunctionSet(const std::string& name) {
    function_set set;

    auto func = std::make_unique<ScalarFunction>(
        name,
        std::vector<LogicalTypeID>{LogicalTypeID::NODE},
        LogicalTypeID::BOOL,
        execFunc<OperatorSet>
    );
    func->bindFunc = bindFunc;
    set.push_back(std::move(func));

    return set;
}

function_set IsArithmeticFunction::getFunctionSet() {
    return makeFunctionSet<ArithmeticSet>(name);
}

function_set IsAssignmentFunction::getFunctionSet() {
    return makeFunctionSet<AssignmentSet>(name);
}

function_set IsArrayAccessFunction::getFunctionSet() {
    return makeFunctionSet<ArrayAccessSet>(name);
}

function_set IsFieldAccessFunction::getFunctionSet() {
    return makeFunctionSet<FieldAccessSet>(name);
}

} // namespace loern_extension
} // namespace lbug