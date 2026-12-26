cmake_minimum_required(VERSION 3.22.1)
project(stockfish)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(SF ${CMAKE_CURRENT_SOURCE_DIR}/stockfish/src)

add_library(stockfish SHARED
    jni_bridge.cpp
    ${SF}/benchmark.cpp
    ${SF}/bitboard.cpp
    ${SF}/evaluate.cpp
    ${SF}/misc.cpp
    ${SF}/movegen.cpp
    ${SF}/movepick.cpp
    ${SF}/position.cpp
    ${SF}/search.cpp
    ${SF}/thread.cpp
    ${SF}/timeman.cpp
    ${SF}/tt.cpp
    ${SF}/uci.cpp
    ${SF}/ucioption.cpp
    ${SF}/tune.cpp
    ${SF}/syzygy/tbprobe.cpp
    ${SF}/nnue/nnue_accumulator.cpp
    ${SF}/nnue/nnue_misc.cpp
    ${SF}/nnue/features/half_ka_v2_hm.cpp
    ${SF}/nnue/network.cpp
    ${SF}/engine.cpp
    ${SF}/score.cpp
    ${SF}/memory.cpp
)

target_include_directories(stockfish PRIVATE
    ${SF}
    ${SF}/incbin
    ${SF}/nnue
    ${SF}/syzygy
)

target_compile_definitions(stockfish PRIVATE
    NDEBUG
    NNUE_EMBEDDING_OFF
    IS_64BIT
    USE_PTHREADS
    USE_POPCNT
    USE_NEON=8
)

target_compile_options(stockfish PRIVATE
    -O2
    -fPIE
    -fPIC
    -frtti
    -fexceptions
    -static-libstdc++
    -static-libgcc
)

target_link_options(stockfish PRIVATE
    -Wl,-z,max-page-size=16384
    -static-libstdc++
    -static-libgcc
)

target_link_libraries(stockfish log atomic m)
