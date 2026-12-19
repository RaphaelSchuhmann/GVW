# Common

add_library(Common INTERFACE)

add_subdirectory(Logger)
add_subdirectory(GVWException)
add_subdirectory(UUID)
add_subdirectory(FileSystemWrapper)

target_link_libraries(Common INTERFACE
        Logger
        GVWException
        UUID
        FileSystemWrapper
)