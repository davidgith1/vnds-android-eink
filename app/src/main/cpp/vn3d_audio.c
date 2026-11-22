/* Sound decoding for the reader's PcmSoundPlayer: Ogg Vorbis (stb_vorbis) and WAV, including
   MS-ADPCM (3DVN's wav.c), to 16-bit PCM. */
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define STB_VORBIS_NO_PUSHDATA_API
#define STB_VORBIS_MAX_CHANNELS 2
#include "3dvn/stb_vorbis.h"
#include "3dvn/wav.h"

#define MAX_DECODED (64 * 1024 * 1024)

static short *decode_wav(const char *path, int *rate, int *channels, long *frames_out)
{
	FILE *file = fopen(path, "rb");
	if (file == NULL) return NULL;
	WavInfo info;
	char reason[64];
	if (!wav_open_info(file, &info, reason, sizeof(reason))) {
		fclose(file);
		return NULL;
	}
	long frames = info.adpcm ? info.frames : info.data_size / (info.bits / 8 * info.channels);
	if (frames <= 0 || frames * info.channels * 2 > MAX_DECODED) {
		fclose(file);
		return NULL;
	}
	unsigned char *packed = malloc((size_t)info.data_size);
	short *out = malloc((size_t)frames * (size_t)info.channels * 2 + (size_t)info.samples_per_block * 4 + 16);
	fseek(file, info.data_offset, SEEK_SET);
	size_t got = packed != NULL ? fread(packed, 1, (size_t)info.data_size, file) : 0;
	fclose(file);
	if (packed == NULL || out == NULL || got == 0) {
		free(packed);
		free(out);
		return NULL;
	}
	long done = 0;
	if (info.adpcm) {
		for (long at = 0; at < (long)got && done < frames; at += info.block_align) {
			long size = (long)got - at < info.block_align ? (long)got - at : info.block_align;
			done += wav_adpcm_block(&info, packed + at, (size_t)size, out + (size_t)done * (size_t)info.channels);
		}
		if (done > frames) done = frames;
	} else if (info.bits == 8) {
		done = (long)got / info.channels;
		for (long i = 0; i < done * info.channels; ++i) out[i] = (short)((packed[i] - 128) << 8);
	} else {
		done = (long)got / (2 * info.channels);
		for (long i = 0; i < done * info.channels; ++i) {   /* WAV is little-endian, like Android */
			out[i] = (short)(packed[2 * i] | packed[2 * i + 1] << 8);
		}
	}
	free(packed);
	*rate = (int)info.rate;
	*channels = info.channels;
	*frames_out = done;
	return out;
}

/* PCM samples (interleaved), with {rate, channels} in info_out; null if it can't be decoded. */
JNIEXPORT jshortArray JNICALL
Java_io_github_davidgith1_vndsandroideink_vn3d_Vn3dNative_decode(JNIEnv *env, jclass cls, jstring path, jintArray info_out)
{
	(void)cls;
	const char *p = (*env)->GetStringUTFChars(env, path, NULL);
	short *samples = NULL;
	int rate = 0, channels = 0;
	long frames = 0;
	FILE *probe = fopen(p, "rb");
	char magic[4] = {0};
	if (probe != NULL) {
		if (fread(magic, 1, 4, probe) != 4) magic[0] = 0;
		fclose(probe);
	}
	if (memcmp(magic, "OggS", 4) == 0) {
		int n = stb_vorbis_decode_filename(p, &channels, &rate, &samples);
		frames = n > 0 ? n : 0;
		if (frames * channels * 2 > MAX_DECODED) frames = 0;
	} else if (memcmp(magic, "RIFF", 4) == 0) {
		samples = decode_wav(p, &rate, &channels, &frames);
	}
	(*env)->ReleaseStringUTFChars(env, path, p);
	if (samples == NULL || frames <= 0 || channels < 1 || channels > 2) {
		free(samples);
		return NULL;
	}
	jsize count = (jsize)(frames * channels);
	jshortArray out = (*env)->NewShortArray(env, count);
	if (out != NULL) (*env)->SetShortArrayRegion(env, out, 0, count, samples);
	free(samples);
	jint info[2] = {rate, channels};
	(*env)->SetIntArrayRegion(env, info_out, 0, 2, info);
	return out;
}
