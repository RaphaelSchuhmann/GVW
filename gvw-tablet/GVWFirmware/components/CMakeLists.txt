# Components

add_library(Components INTERFACE)

add_subdirectory(SystemManager)
add_subdirectory(Common/Logger)

target_link_libraries(Components INTERFACE
        SystemManager
        Logger
)