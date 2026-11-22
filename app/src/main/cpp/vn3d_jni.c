/* JNI bridge for io.github.davidgith1.vndsandroideink.vn3d.Vn3dNative. */
#include <jni.h>
#include <stdlib.h>
#include <string.h>

#include "vn3d_session.h"

#define CLASS(name) Java_io_github_davidgith1_vndsandroideink_vn3d_Vn3dNative_##name

static jstring str(JNIEnv *env, const char *text)
{
	return (*env)->NewStringUTF(env, text != NULL ? text : "");
}

static jobjectArray strings(JNIEnv *env, const char **items, int count)
{
	jclass string_class = (*env)->FindClass(env, "java/lang/String");
	jobjectArray array = (*env)->NewObjectArray(env, count, string_class, NULL);
	for (int i = 0; i < count; ++i) {
		jstring item = str(env, items[i]);
		(*env)->SetObjectArrayElement(env, array, i, item);
		(*env)->DeleteLocalRef(env, item);
	}
	return array;
}

/* Event as strings: type, speaker, text, name, asset, pos, seconds, color, choices... */
static jobjectArray event_array(JNIEnv *env, const GsEvent *e)
{
	char type[8], seconds[32], color[16];
	snprintf(type, sizeof(type), "%d", (int)e->type);
	snprintf(seconds, sizeof(seconds), "%g", e->seconds);
	snprintf(color, sizeof(color), "%u", e->color);
	const char *items[8 + GS_MAX_CHOICES];
	int count = 0;
	items[count++] = type;
	items[count++] = e->speaker;
	items[count++] = e->text;
	items[count++] = e->name;
	items[count++] = e->asset;
	items[count++] = e->pos;
	items[count++] = seconds;
	items[count++] = color;
	for (int i = 0; e->type == GS_EV_MENU && i < e->choice_count && i < GS_MAX_CHOICES; ++i) {
		items[count++] = e->choices[i];
	}
	return strings(env, items, count);
}

static Vn3d *game_of(jlong handle) { return (Vn3d *)(intptr_t)handle; }

JNIEXPORT jlong JNICALL CLASS(open)(JNIEnv *env, jclass cls, jstring dir, jstring saves, jstring name,
	jobjectArray error_out)
{
	(void)cls;
	const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
	const char *s = (*env)->GetStringUTFChars(env, saves, NULL);
	const char *n = (*env)->GetStringUTFChars(env, name, NULL);
	char error[512] = "";
	Vn3d *game = vn3d_open(d, s, n, error, sizeof(error));
	(*env)->ReleaseStringUTFChars(env, dir, d);
	(*env)->ReleaseStringUTFChars(env, saves, s);
	(*env)->ReleaseStringUTFChars(env, name, n);
	if (game == NULL && error_out != NULL && (*env)->GetArrayLength(env, error_out) > 0) {
		jstring message = str(env, error);
		(*env)->SetObjectArrayElement(env, error_out, 0, message);
	}
	return (jlong)(intptr_t)game;
}

JNIEXPORT void JNICALL CLASS(close)(JNIEnv *env, jclass cls, jlong handle)
{
	(void)env; (void)cls;
	vn3d_close(game_of(handle));
}

JNIEXPORT jobjectArray JNICALL CLASS(next)(JNIEnv *env, jclass cls, jlong handle)
{
	(void)cls;
	return event_array(env, vn3d_next(game_of(handle)));
}

JNIEXPORT jobjectArray JNICALL CLASS(current)(JNIEnv *env, jclass cls, jlong handle)
{
	(void)cls;
	return event_array(env, vn3d_event(game_of(handle)));
}

JNIEXPORT jboolean JNICALL CLASS(choose)(JNIEnv *env, jclass cls, jlong handle, jint index)
{
	(void)env; (void)cls;
	return vn3d_choose(game_of(handle), index) ? JNI_TRUE : JNI_FALSE;
}

/* bg, music, then for each active sprite: name, asset, pos */
JNIEXPORT jobjectArray JNICALL CLASS(scene)(JNIEnv *env, jclass cls, jlong handle)
{
	(void)cls;
	const Scene *scene = vn3d_scene(game_of(handle));
	const char *items[2 + 3 * MAX_SPRITES];
	int count = 0;
	items[count++] = scene->bg;
	items[count++] = scene->music;
	for (int i = 0; i < MAX_SPRITES; ++i) {
		if (!scene->sprites[i].active) continue;
		items[count++] = scene->sprites[i].name;
		items[count++] = scene->sprites[i].asset;
		items[count++] = scene->sprites[i].pos;
	}
	return strings(env, items, count);
}

/* oldest first: speaker, text, speaker, text, ... */
JNIEXPORT jobjectArray JNICALL CLASS(backlog)(JNIEnv *env, jclass cls, jlong handle)
{
	(void)cls;
	const Backlog *log = vn3d_backlog(game_of(handle));
	const char *items[2 * BACKLOG_MAX];
	int count = 0;
	for (int i = 0; i < log->count && i < BACKLOG_MAX; ++i) {
		const BacklogEntry *entry = &log->entries[(log->start + i) % BACKLOG_MAX];
		items[count++] = entry->speaker;
		items[count++] = entry->text;
	}
	return strings(env, items, count);
}

JNIEXPORT jstring JNICALL CLASS(variable)(JNIEnv *env, jclass cls, jlong handle, jstring name)
{
	(void)cls;
	const char *n = (*env)->GetStringUTFChars(env, name, NULL);
	const char *value = vn3d_variable(game_of(handle), n);
	(*env)->ReleaseStringUTFChars(env, name, n);
	return value != NULL ? str(env, value) : NULL;
}

JNIEXPORT void JNICALL CLASS(reloadGlobals)(JNIEnv *env, jclass cls, jlong handle)
{
	(void)env; (void)cls;
	vn3d_reload_globals(game_of(handle));
}

JNIEXPORT jstring JNICALL CLASS(script)(JNIEnv *env, jclass cls, jlong handle)
{
	(void)cls;
	return str(env, vn3d_script(game_of(handle)));
}

JNIEXPORT jint JNICALL CLASS(pc)(JNIEnv *env, jclass cls, jlong handle)
{
	(void)env; (void)cls;
	return vn3d_pc(game_of(handle));
}

/* null on success, else the reason */
JNIEXPORT jstring JNICALL CLASS(save)(JNIEnv *env, jclass cls, jlong handle, jstring path, jstring preview)
{
	(void)cls;
	const char *p = (*env)->GetStringUTFChars(env, path, NULL);
	const char *v = (*env)->GetStringUTFChars(env, preview, NULL);
	char error[256];
	int result = vn3d_save(game_of(handle), p, v, error, sizeof(error));
	(*env)->ReleaseStringUTFChars(env, path, p);
	(*env)->ReleaseStringUTFChars(env, preview, v);
	return result == 0 ? NULL : str(env, error);
}

JNIEXPORT jstring JNICALL CLASS(load)(JNIEnv *env, jclass cls, jlong handle, jstring path)
{
	(void)cls;
	const char *p = (*env)->GetStringUTFChars(env, path, NULL);
	char error[256];
	int result = vn3d_load(game_of(handle), p, error, sizeof(error));
	(*env)->ReleaseStringUTFChars(env, path, p);
	return result == 0 ? NULL : str(env, error);
}

/* time saved (seconds), or 0 if not a save; and its preview text into preview_out[0] */
JNIEXPORT jlong JNICALL CLASS(peek)(JNIEnv *env, jclass cls, jbyteArray header, jobjectArray preview_out)
{
	(void)cls;
	jsize length = (*env)->GetArrayLength(env, header);
	jbyte *bytes = (*env)->GetByteArrayElements(env, header, NULL);
	SaveHeader h;
	int ok = save_peek((const unsigned char *)bytes, (size_t)length, &h);
	(*env)->ReleaseByteArrayElements(env, header, bytes, JNI_ABORT);
	if (!ok) return 0;
	if (preview_out != NULL && (*env)->GetArrayLength(env, preview_out) > 0) {
		jstring preview = str(env, h.preview);
		(*env)->SetObjectArrayElement(env, preview_out, 0, preview);
	}
	return (jlong)h.saved_at;
}

/* A save rewritten in the shared format (older Wii U saves are converted); other data as is. */
JNIEXPORT jbyteArray JNICALL CLASS(portable)(JNIEnv *env, jclass cls, jbyteArray data)
{
	(void)cls;
	jsize length = (*env)->GetArrayLength(env, data);
	jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
	jbyteArray out = (*env)->NewByteArray(env, length);
	(*env)->SetByteArrayRegion(env, out, 0, length, bytes);
	SaveData *save = (size_t)length >= SAVE_FILE_SIZE ? malloc(sizeof(*save)) : NULL;
	if (save != NULL && save_decode((const unsigned char *)bytes, (size_t)length, save)) {
		unsigned char *encoded = malloc(SAVE_FILE_SIZE);
		if (encoded != NULL) {
			save_encode(save, encoded);
			(*env)->SetByteArrayRegion(env, out, 0, SAVE_FILE_SIZE, (const jbyte *)encoded);
			free(encoded);
		}
	}
	free(save);
	(*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
	return out;
}
