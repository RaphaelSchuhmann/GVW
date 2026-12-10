# Components

add_library(Components INTERFACE)

add_subdirectory(SystemManager)

target_link_libraries(Components INTERFACE
    SystemManager
)