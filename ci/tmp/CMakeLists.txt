cmake_minimum_required(VERSION 3.22.1)
project(onit_translate_only C CXX)
set(CMAKE_CXX_STANDARD 17)
add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../app/src/main/cpp/translate translate)
