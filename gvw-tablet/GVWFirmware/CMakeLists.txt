# GVW-Firmware

cmake_minimum_required(VERSION 4.3)

project(GVWFirmware
        VERSION 0.1.0
        LANGUAGES CXX
)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_subdirectory(components)
#add_subdirectory(tests) -> re-add when tests are written

add_executable(GVWFirmware
        src/main.cpp
)