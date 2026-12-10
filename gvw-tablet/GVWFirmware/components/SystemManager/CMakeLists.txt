# SystemManager

add_library(SystemManager INTERFACE
        inc/SystemManager.h
        src/SystemManager.cpp
)

target_include_directories(SystemManager
        PUBLIC
        $<BUILD_INTERFACE:${CMAKE_CURRENT_SOURCE_DIR}/inc>
        PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/src
)