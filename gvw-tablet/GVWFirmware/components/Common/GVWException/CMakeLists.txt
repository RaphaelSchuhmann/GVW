# GVWException

add_library(GVWException INTERFACE
        inc/OpenFileException.h
)

target_include_directories(GVWException
        INTERFACE
        $<BUILD_INTERFACE:${CMAKE_CURRENT_SOURCE_DIR}/inc>
)