cmake_minimum_required(VERSION 3.22.1)
project(starai_timer LANGUAGES CXX)
add_library(starai_timer SHARED gpu_timer.cpp)
target_compile_features(starai_timer PRIVATE cxx_std_17)
target_link_libraries(starai_timer PRIVATE EGL GLESv3)

# Android devices can use 16 KiB memory pages; keep ELF LOAD segments compatible.
target_link_options(starai_timer PRIVATE "-Wl,-z,max-page-size=16384")
