# UUID

add_library(UUID INTERFACE
        inc/UUID.h
)

target_include_directories(UUID
        INTERFACE
        $<BUILD_INTERFACE:${CMAKE_CURRENT_SOURCE_DIR}/inc>
)