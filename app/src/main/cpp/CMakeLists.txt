# Native "stack smash" trigger for RCM payload injection (see rcm_smash.c).
# Adapted from "JNI sources/linux" of the desktop NS-USBloader.
cmake_minimum_required(VERSION 3.22.1)
project("rcm-smash" C)

add_library(rcm-smash SHARED rcm_smash.c)
target_link_libraries(rcm-smash log)
