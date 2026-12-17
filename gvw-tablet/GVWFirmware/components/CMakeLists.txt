# Components

add_library(Components INTERFACE)

add_subdirectory(SystemManager)
add_subdirectory(Common)

target_link_libraries(Components INTERFACE
        SystemManager
        Common
)