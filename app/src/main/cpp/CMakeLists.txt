cmake_minimum_required(VERSION 3.22)
project(vn3d C)

# 3DVN's script VM and save format (copied from 3DVN-wiiu, see 3dvn/README.md) plus the
# session / JNI layer for the reader.
add_library(vn3d SHARED
	3dvn/gs.c
	3dvn/savefile.c
	3dvn/wav.c
	vn3d_audio.c
	vn3d_session.c
	vn3d_jni.c)
target_compile_options(vn3d PRIVATE -O2 -Wall)
target_link_libraries(vn3d m)
