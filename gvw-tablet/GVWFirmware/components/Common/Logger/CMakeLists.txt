# Logger

add_library(Logger STATIC
        inc/Log.h
        inc/Logger.h
        inc/LogWriter.h
        src/Logger.cpp
        src/LogWriter.cpp
)

target_include_directories(Logger
        PUBLIC
        $<BUILD_INTERFACE:${CMAKE_CURRENT_SOURCE_DIR}/inc>
        PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/src
)

target_link_libraries(Logger PUBLIC
        GVWException
        UUID
        FileSystemWrapper
)