cmake_minimum_required(VERSION 3.22.1)
project(sigrepro C)

add_library(sigrepro SHARED segv_handler.c)
target_link_libraries(sigrepro log)
