cmake_minimum_required(VERSION 3.22.1)

project("upipos_node")

add_library(
        node-bridge
        SHARED
        native-lib.cpp
)

find_library(
        log-lib
        log
)

add_library(node SHARED IMPORTED)
set_target_properties(node PROPERTIES IMPORTED_LOCATION
        ${CMAKE_CURRENT_SOURCE_DIR}/../jniLibs/${ANDROID_ABI}/libnode.so)

target_link_libraries(
        node-bridge
        node
        ${log-lib}
)
