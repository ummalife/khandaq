project(qtox_warnings)

add_library(${PROJECT_NAME} INTERFACE)
add_library(qtox::warnings ALIAS ${PROJECT_NAME})

if("${CMAKE_CXX_COMPILER_ID}" STREQUAL "Clang")
    if("${CMAKE_CXX_COMPILER_FRONTEND_VARIANT}" STREQUAL "MSVC")
        set(CLANGCL ON)
    else()
        set(CLANG ON)
    endif()
elseif("${CMAKE_CXX_COMPILER_ID}" STREQUAL "AppleClang")
    # KHANDAQ (12.12.2026): the compiler of Xcode, as the macOS builds use it, is its own id, so none of the
    # Clang warnings below reached a Mac build, and a -Wshadow that stops the strict Windows release build went
    # through the Mac unseen. It takes the warnings of Clang now, not the code generation flags (-fno-common,
    # -fstrict-overflow, -ftrapv), which would change how the macOS app runs, nor -pedantic-errors, which would
    # make an error of every Mac build out of a variable length array (src/platform/camera/avfoundation.mm), a
    # warning Apple's compiler gives anyway.
    set(APPLECLANG ON)
endif()

include(CheckCXXCompilerFlag)
CHECK_CXX_COMPILER_FLAG(-Wweak-vtables COMPILER_SUPPORTS_WARNING_WEAK_VTABLES)
CHECK_CXX_COMPILER_FLAG(-Wdate-time COMPILER_SUPPORTS_WDATE_TIME)
if(APPLECLANG)
    CHECK_CXX_COMPILER_FLAG(-Wvla-cxx-extension COMPILER_SUPPORTS_WARNING_VLA_CXX_EXTENSION)
endif()

target_compile_options(${PROJECT_NAME} INTERFACE
    $<$<OR:$<BOOL:${CLANG}>,$<CXX_COMPILER_ID:GNU>>:
        -fno-common;
        -fstrict-overflow;
        -ftrapv;
        -pedantic-errors;
    >
    $<$<OR:$<BOOL:${CLANG}>,$<BOOL:${APPLECLANG}>,$<CXX_COMPILER_ID:GNU>>:
        -Wall;
        -Wcast-align;
        -Wdouble-promotion;
        -Wextra;
        -Wformat=2;
        -Wmissing-declarations;
        -Wnon-virtual-dtor;
        -Wnull-dereference;
        -Wold-style-cast;
        -Woverloaded-virtual;
        -Wshadow;
        -Wsign-compare;
        -Wundef;
    >
    $<$<CXX_COMPILER_ID:GNU>:
        -Wduplicated-cond;
        -Wlogical-op;
    >
    $<$<OR:$<BOOL:${CLANG}>,$<BOOL:${APPLECLANG}>>:
        -Wmissing-variable-declarations;
        -Wno-gnu-zero-variadic-macro-arguments; # Required for gtest 1.10.
    >
    $<$<OR:$<BOOL:${CLANGCL}>,$<CXX_COMPILER_ID:MSVC>>:
        /permissive-;
        /W4;
        /w14254; # 'operator': conversion from 'type1:field_bits' to
                 # 'type2:field_bits', possible loss of data
        /w14263; # 'function': member function does not override any base class
                 # virtual member function
        /w14265; # 'classname': class has virtual functions, but destructor is not
                 # virtual instances of this class may not be destructed correctly
        /w14287; # 'operator': unsigned/negative constant mismatch
        /w14289; # nonstandard extension used: 'variable': loop control variable
                 # declared in the for-loop is used outside the for-loop scope
        /w14296; # 'operator': expression is always 'boolean_value'
        /w14311; # 'variable': pointer truncation from 'type1' to 'type2'
        /w14545; # expression before comma evaluates to a function which is missing
                 # an argument list
        /w14546; # function call before comma missing argument list
        /w14547; # 'operator': operator before comma has no effect; expected
                 # operator with side-effect
        /w14549; # 'operator': operator before comma has no effect; did you intend
                 # 'operator'?
        /w14555; # expression has no effect; expected expression with side- effect
        /w14619; # pragma warning: there is no warning number 'number'
        /w14640; # Enable warning on thread un-safe static member initialization
        /w14826; # Conversion from 'type1' to 'type_2' is sign-extended. This may
                 # cause unexpected runtime behavior.
        /w14928; # illegal copy-initialization; more than one user-defined
                 # conversion has been implicitly applied
        /wd4244; # 'argument': conversion from 'int' to 'unsigned char', possible
                 # loss of data # This one is sort of required for gtest.
        /WX;
    >
    $<$<BOOL:${STRICT_OPTIONS}>:
        -Werror;
    >
    $<$<BOOL:${COMPILER_SUPPORTS_WARNING_WEAK_VTABLES}>:
        -Wweak-vtables; # https://llvm.org/docs/CodingStandards.html#provide-a-virtual-method-anchor-for-classes-in-headers
    >
    $<$<BOOL:${COMPILER_SUPPORTS_WDATE_TIME}>:
        -Wdate-time; # avoid timestamps in binary for reproducible builds, not added until GCC 4.9
    >
    $<$<AND:$<NOT:$<BOOL:${WIN32}>>,$<NOT:$<BOOL:${HAIKU}>>>:
        -Wstack-protector;
    >
    # KHANDAQ (12.12.2026): AppleClang takes the warnings of Clang less those whose places would need the code
    # changed, not only renamed (the Mac build of every target, 12.12.2026): -Wdouble-promotion (a float stored
    # in a qreal, 8 places, src/chatlog/content/airlabel.cpp and two more), -Wold-style-cast
    # (src/platform/capture_osx.mm), -Wunused-lambda-capture (src/widget/air/airlockflow.cpp,
    # test/model/airmodel_test.cpp) and -Wunused-private-field (src/widget/trayicons.h). What Apple's compiler
    # warned of before (11 deprecated declarations, 2 weak vtables, the variable length array of
    # src/platform/camera/avfoundation.mm, an override not marked in test/persistence/smileypack_test.cpp) stays
    # a warning with STRICT_OPTIONS too, so that a strict Mac build is made and stops at what the set finds.
    $<$<BOOL:${APPLECLANG}>:
        -Wno-double-promotion;
        -Wno-old-style-cast;
        -Wno-unused-lambda-capture;
        -Wno-unused-private-field;
        -Wno-error=deprecated-declarations;
        -Wno-error=weak-vtables;
        -Wno-error=inconsistent-missing-override;
    >
    $<$<AND:$<BOOL:${APPLECLANG}>,$<BOOL:${COMPILER_SUPPORTS_WARNING_VLA_CXX_EXTENSION}>>:
        -Wno-error=vla-cxx-extension;
    >
)
