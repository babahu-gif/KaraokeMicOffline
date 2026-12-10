cmake_minimum_required(VERSION 3.22.1)
project("karaokemic")

find_package(oboe REQUIRED CONFIG)

add_library(
    karaokemic
    SHARED
    audio_engine.cpp
)

target_link_libraries(
    karaokemic
    oboe::oboe
    log
)
