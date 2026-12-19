# FileSystemWrapper

add_library(FileSystemWrapper STATIC
        inc/FileSystemWrapper.h
        src/FileSystemWrapper.cpp
)

target_include_directories(FileSystemWrapper
        PUBLIC
        $<BUILD_INTERFACE:${CMAKE_CURRENT_SOURCE_DIR}/inc>
        PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/src
)

target_link_libraries(FileSystemWrapper PUBLIC
        GVWException
)
