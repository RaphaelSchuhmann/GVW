# Common

add_library(Common INTERFACE)

add_subdirectory(Logger)
add_subdirectory(GVWException)

target_link_libraries(Common INTERFACE
        Logger
        GVWException
)