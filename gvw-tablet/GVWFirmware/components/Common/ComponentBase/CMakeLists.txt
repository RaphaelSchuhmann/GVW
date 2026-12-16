# ComponentBase

add_library(ComponentBase STATIC
        inc/IComponent.h
)

target_include_directories(ComponentBase
        PUBLIC
        $<BUILD_INTERFACE:${CMAKE_CURRENT_SOURCE_DIR}/inc>
)