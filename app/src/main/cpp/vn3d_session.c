#include "vn3d_session.h"

#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>

#define MAX_GLOBALS 2048   /* as 3DVN (GS_MAX_VARS); Tsukihime keeps ~310 (endings, scenes seen) */

struct Vn3d {
	char game_dir[512], saves_dir[512], name[128];
	char script[GS_STR_LEN];          /* current chapter script, "" = main.3vs */
	GsProgram *program;
	GsState state;
	Scene scene;
	Backlog backlog;
	GsEvent event;
	unsigned script_hash;
	struct { char name[GS_NAME_LEN]; long number; } globals[MAX_GLOBALS];
	int global_count;
};

/* ---- files ---- */

static unsigned char *read_whole(const char *path, size_t *size)
{
	FILE *file = fopen(path, "rb");
	if (file == NULL) return NULL;
	fseek(file, 0, SEEK_END);
	long length = ftell(file);
	fseek(file, 0, SEEK_SET);
	unsigned char *data = length >= 0 ? malloc((size_t)length + 1) : NULL;
	if (data != NULL && fread(data, 1, (size_t)length, file) != (size_t)length) {
		free(data);
		data = NULL;
	}
	fclose(file);
	if (data != NULL) {
		data[length] = '\0';
		if (size != NULL) *size = (size_t)length;
	}
	return data;
}

static void hash_bytes(unsigned *hash, const unsigned char *data, size_t size)
{
	for (size_t i = 0; i < size; ++i) *hash = (*hash ^ data[i]) * 16777619u;
}

typedef struct {
	Vn3d *game;
	int hashing;
} LoaderContext;

/* Includes come from the game folder; while loading main.3vs they count towards the save
   fingerprint (as in 3DVN's main.c), for chapter scripts they don't. */
static char *load_include(const char *name, void *context)
{
	LoaderContext *ctx = context;
	if (strstr(name, "..") != NULL || name[0] == '/' || strchr(name, ':') != NULL) return NULL;
	char path[1024];
	size_t size = 0;
	snprintf(path, sizeof(path), "%s/%s", ctx->game->game_dir, name);
	unsigned char *data = read_whole(path, &size);
	if (data != NULL && ctx->hashing) hash_bytes(&ctx->game->script_hash, data, size);
	return (char *)data;
}

/* ---- globals (g_*): kept across new games and saves, in <saves>/<name>.3vglobal ---- */

static void globals_path(const Vn3d *game, char *path, size_t size)
{
	snprintf(path, size, "%s/%s.3vglobal", game->saves_dir, game->name);
}

static void globals_load(Vn3d *game)
{
	char path[1024], line[128];
	game->global_count = 0;
	globals_path(game, path, sizeof(path));
	FILE *file = fopen(path, "r");
	if (file == NULL) return;
	while (game->global_count < MAX_GLOBALS && fgets(line, sizeof(line), file) != NULL) {
		char name[GS_NAME_LEN];
		long number;
		if (sscanf(line, "%31s %ld", name, &number) == 2 && name[0] == 'g' && name[1] == '_') {
			snprintf(game->globals[game->global_count].name, GS_NAME_LEN, "%s", name);
			game->globals[game->global_count++].number = number;
		}
	}
	fclose(file);
}

static void globals_apply(Vn3d *game)
{
	for (int i = 0; i < game->global_count; ++i) {
		gs_variable_set_number(&game->state, game->globals[i].name, game->globals[i].number);
	}
}

static void globals_save(Vn3d *game)
{
	char path[1024], temporary[1040];
	mkdir(game->saves_dir, 0777);
	globals_path(game, path, sizeof(path));
	snprintf(temporary, sizeof(temporary), "%s.tmp", path);
	FILE *file = fopen(temporary, "w");
	if (file == NULL) return;
	for (int i = 0; i < game->global_count; ++i) {
		fprintf(file, "%s %ld\n", game->globals[i].name, game->globals[i].number);
	}
	if (fclose(file) == 0) rename(temporary, path);
}

static void globals_sync(Vn3d *game)
{
	int changed = 0;
	for (int v = 0; v < game->state.var_count; ++v) {
		const GsVar *var = &game->state.vars[v];
		if (var->name[0] != 'g' || var->name[1] != '_' || var->value.is_str) continue;
		int found = 0;
		for (int i = 0; i < game->global_count && !found; ++i) {
			if (strcmp(game->globals[i].name, var->name) == 0) {
				found = 1;
				if (game->globals[i].number != var->value.num) {
					game->globals[i].number = var->value.num;
					changed = 1;
				}
			}
		}
		if (!found && game->global_count < MAX_GLOBALS) {
			snprintf(game->globals[game->global_count].name, GS_NAME_LEN, "%s", var->name);
			game->globals[game->global_count++].number = var->value.num;
			changed = 1;
		}
	}
	if (changed) globals_save(game);
}

/* ---- scripts ---- */

static int switch_script(Vn3d *game, const char *name)
{
	if (strstr(name, "..") != NULL || name[0] == '/' || strchr(name, ':') != NULL) return 0;
	char path[1024], error[GS_TEXT_LEN];
	if (name[0]) snprintf(path, sizeof(path), "%s/%s.3vs", game->game_dir, name);
	else snprintf(path, sizeof(path), "%s/main.3vs", game->game_dir);
	char *source = (char *)read_whole(path, NULL);
	if (source == NULL) return 0;
	LoaderContext ctx = {game, 0};
	GsProgram *next = gs_compile_ex(source, load_include, &ctx, error, sizeof(error));
	free(source);
	if (next == NULL) return 0;
	gs_free(game->program);
	game->program = next;
	snprintf(game->script, sizeof(game->script), "%s", name);
	return 1;
}

Vn3d *vn3d_open(const char *game_dir, const char *saves_dir, const char *name, char *error, size_t size)
{
	Vn3d *game = calloc(1, sizeof(*game));
	if (game == NULL) {
		snprintf(error, size, "out of memory");
		return NULL;
	}
	snprintf(game->game_dir, sizeof(game->game_dir), "%s", game_dir);
	snprintf(game->saves_dir, sizeof(game->saves_dir), "%s", saves_dir);
	snprintf(game->name, sizeof(game->name), "%s", name);
	char path[1024];
	size_t length = 0;
	snprintf(path, sizeof(path), "%s/main.3vs", game_dir);
	unsigned char *source = read_whole(path, &length);
	if (source == NULL) {
		snprintf(error, size, "can't read main.3vs (%s)", strerror(errno));
		free(game);
		return NULL;
	}
	game->script_hash = 2166136261u;
	hash_bytes(&game->script_hash, source, length);
	LoaderContext ctx = {game, 1};
	char compile_error[GS_TEXT_LEN];
	game->program = gs_compile_ex((const char *)source, load_include, &ctx, compile_error, sizeof(compile_error));
	free(source);
	if (game->program == NULL) {
		snprintf(error, size, "%s", compile_error);
		free(game);
		return NULL;
	}
	gs_state_init(game->program, &game->state);
	globals_load(game);
	globals_apply(game);
	return game;
}

void vn3d_close(Vn3d *game)
{
	if (game == NULL) return;
	gs_free(game->program);
	free(game);
}

static void backlog_push(Vn3d *game, const GsEvent *e)
{
	Backlog *log = &game->backlog;
	int slot;
	if (log->count < BACKLOG_MAX) {
		slot = (log->start + log->count++) % BACKLOG_MAX;
	} else {
		slot = log->start;
		log->start = (log->start + 1) % BACKLOG_MAX;
	}
	BacklogEntry *entry = &log->entries[slot];
	snprintf(entry->speaker, sizeof(entry->speaker), "%s", e->speaker);
	snprintf(entry->text, sizeof(entry->text), "%s", e->text);
	entry->color = e->color;
}

static Sprite *find_sprite(Vn3d *game, const char *name)
{
	for (int i = 0; i < MAX_SPRITES; ++i) {
		if (game->scene.sprites[i].active && strcmp(game->scene.sprites[i].name, name) == 0) {
			return &game->scene.sprites[i];
		}
	}
	return NULL;
}

/* The scene as 3DVN keeps it (see apply_event_to_scene in main.c); there are no fades on
   e-ink, so everything is at its end state right away. */
static void apply_to_scene(Vn3d *game, const GsEvent *e)
{
	Scene *scene = &game->scene;
	if (e->type == GS_EV_BG || e->type == GS_EV_BGLOOP) {
		scene->bg_prev[0] = '\0';
		snprintf(scene->bg, sizeof(scene->bg), "%s", e->asset);
		scene->bg_duration = 0.0f;
		scene->bg_elapsed = 0.0f;
	} else if (e->type == GS_EV_SHOW) {
		Sprite *sprite = find_sprite(game, e->name);
		for (int i = 0; i < MAX_SPRITES && sprite == NULL; ++i) {
			if (!scene->sprites[i].active) sprite = &scene->sprites[i];
		}
		if (sprite == NULL) return;
		sprite->active = 1;
		snprintf(sprite->name, sizeof(sprite->name), "%s", e->name);
		snprintf(sprite->asset, sizeof(sprite->asset), "%s", e->asset);
		snprintf(sprite->pos, sizeof(sprite->pos), "%s", e->pos);
		sprite->alpha = sprite->to = 1.0f;
		sprite->from = 0.0f;
		sprite->duration = sprite->elapsed = 0.0f;
	} else if (e->type == GS_EV_HIDE && strcmp(e->name, "*") == 0) {   /* hide *: all sprites */
		memset(scene->sprites, 0, sizeof(scene->sprites));
	} else if (e->type == GS_EV_HIDE) {
		Sprite *sprite = find_sprite(game, e->name);
		if (sprite != NULL) memset(sprite, 0, sizeof(*sprite));
	} else if (e->type == GS_EV_MUSIC) {
		snprintf(scene->music, sizeof(scene->music), "%s", e->asset);
	}
}

/* The story ended: remember in which chapter (g_end_<chapter>), as 3DVN does. */
static void record_story_end(Vn3d *game)
{
	const char *base = game->script[0] ? game->script : "main";
	const char *slash = strrchr(base, '/');
	if (slash != NULL) base = slash + 1;
	char name[GS_NAME_LEN];
	snprintf(name, sizeof(name), "g_end_%s", base);
	gs_variable_set_number(&game->state, name, 1);
}

const GsEvent *vn3d_next(Vn3d *game)
{
	for (;;) {
		gs_next(game->program, &game->state, &game->event);
		GsEvent *e = &game->event;
		if (e->type == GS_EV_SCRIPT) {
			if (!switch_script(game, e->asset)) {
				e->type = GS_EV_ERROR;
				snprintf(e->text, sizeof(e->text), "can't open chapter script %s", e->asset);
				return e;
			}
			continue;
		}
		if (e->type == GS_EV_GALLERY || e->type == GS_EV_VIDEO || e->type == GS_EV_WAITBG
			|| e->type == GS_EV_EFFECT) {
			continue;   /* nothing to show on e-ink */
		}
		apply_to_scene(game, e);
		if (e->type == GS_EV_SAY) backlog_push(game, e);
		if (e->type == GS_EV_END) record_story_end(game);
		globals_sync(game);
		return e;
	}
}

void vn3d_reload_globals(Vn3d *game)
{
	struct { char name[GS_NAME_LEN]; long number; } held[MAX_GLOBALS];
	int held_count = game->global_count;
	memcpy(held, game->globals, sizeof(held[0]) * (size_t)held_count);
	globals_load(game);
	for (int h = 0; h < held_count; ++h) {
		int found = 0;
		for (int i = 0; i < game->global_count && !found; ++i) {
			if (strcmp(game->globals[i].name, held[h].name) == 0) {
				found = 1;
				if (held[h].number > game->globals[i].number) game->globals[i].number = held[h].number;
			}
		}
		if (!found && game->global_count < MAX_GLOBALS) {
			snprintf(game->globals[game->global_count].name, GS_NAME_LEN, "%s", held[h].name);
			game->globals[game->global_count++].number = held[h].number;
		}
	}
	globals_apply(game);
	globals_save(game);
}

const GsEvent *vn3d_event(const Vn3d *game) { return &game->event; }
const Scene *vn3d_scene(const Vn3d *game) { return &game->scene; }
const Backlog *vn3d_backlog(const Vn3d *game) { return &game->backlog; }
const char *vn3d_variable(const Vn3d *game, const char *name) { return gs_variable_text(&game->state, name); }
const char *vn3d_script(const Vn3d *game) { return game->script; }
int vn3d_pc(const Vn3d *game) { return game->state.pc; }

int vn3d_choose(Vn3d *game, int index)
{
	return gs_choose(game->program, &game->state, index);
}

/* ---- saves ---- */

int vn3d_save(Vn3d *game, const char *path, const char *preview, char *error, size_t size)
{
	SaveData *data = calloc(1, sizeof(*data));
	unsigned char *encoded = malloc(SAVE_FILE_SIZE);
	if (data == NULL || encoded == NULL) {
		free(data);
		free(encoded);
		snprintf(error, size, "out of memory");
		return -1;
	}
	data->header.magic = SAVE_MAGIC;
	data->header.script_hash = game->script_hash;
	data->header.saved_at = (long long)time(NULL);
	snprintf(data->header.preview, sizeof(data->header.preview), "%s", preview);
	data->state = game->state;
	data->scene = game->scene;
	data->event = game->event;
	data->backlog = game->backlog;
	save_encode(data, encoded);
	/* variables past the main block's 128 (large VNDS conversions), as 3DVN writes them */
	size_t vars_cap = (size_t)(GS_MAX_VARS - SAVE_FILE_VARS) * (GS_NAME_LEN + GS_STR_LEN + 8) + 8;
	unsigned char *vars = malloc(vars_cap);
	size_t vars_size = vars != NULL ? save_encode_vars(data, vars, vars_cap) : 0;
	free(data);
	/* the background-loop block every 3DVN save carries (no loop running here) */
	GsBgLoop loop;
	memset(&loop, 0, sizeof(loop));
	unsigned char loop_data[GS_BGLOOP_SAVE_SIZE];
	char temporary[1040];
	snprintf(temporary, sizeof(temporary), "%s.tmp", path);
	mkdir(game->saves_dir, 0777);
	FILE *file = fopen(temporary, "wb");
	int ok = file != NULL && gs_bgloop_encode(&loop, loop_data)
		&& fwrite(encoded, SAVE_FILE_SIZE, 1, file) == 1
		&& fwrite(loop_data, sizeof(loop_data), 1, file) == 1
		&& (game->state.var_count <= SAVE_FILE_VARS
			|| (vars_size > 0 && fwrite(vars, 1, vars_size, file) == vars_size));
	if (file != NULL) ok = fclose(file) == 0 && ok;
	free(encoded);
	free(vars);
	if (!ok || rename(temporary, path) != 0) {
		remove(temporary);
		snprintf(error, size, "can't write the save (%s)", strerror(errno));
		return -1;
	}
	return 0;
}

/* A save from another version of the game: continue right after the same line of
   dialogue (see relocate_save in 3DVN's main.c). */
static const char *relocate(Vn3d *game, SaveData *data)
{
	if (data->state.call_depth != 0) return "saved inside a subroutine; can't continue it in this version";
	if (data->event.type != GS_EV_SAY) {
		const Backlog *log = &data->backlog;
		if (log->count <= 0 || log->count > BACKLOG_MAX) return "save is from a different script version";
		const BacklogEntry *last = &log->entries[(log->start + log->count - 1) % BACKLOG_MAX];
		memset(&data->event, 0, sizeof(data->event));
		data->event.type = GS_EV_SAY;
		snprintf(data->event.speaker, sizeof(data->event.speaker), "%s", last->speaker);
		snprintf(data->event.text, sizeof(data->event.text), "%s", last->text);
		data->event.color = last->color;
	}
	int at = gs_find_say(game->program, data->event.text, data->state.pc - 1);
	if (at < 0) return "this line is not in the updated game";
	data->state.pc = at + 1;
	data->state.pending_menu = -1;
	data->state.pending_count = 0;
	return NULL;
}

int vn3d_load(Vn3d *game, const char *path, char *error, size_t size)
{
	size_t length = 0;
	unsigned char *bytes = read_whole(path, &length);
	SaveData *data = bytes != NULL ? malloc(sizeof(*data)) : NULL;
	int decoded = data != NULL && save_decode(bytes, length, data);
	if (decoded && length > SAVE_FILE_SIZE + GS_BGLOOP_SAVE_SIZE
		&& save_decode_vars(bytes + SAVE_FILE_SIZE + GS_BGLOOP_SAVE_SIZE,
			length - SAVE_FILE_SIZE - GS_BGLOOP_SAVE_SIZE, data) < 0)
		decoded = 0;
	if (!decoded) {
		snprintf(error, size, bytes == NULL ? "slot is empty" : "not a 3DVN save");
		free(bytes);
		free(data);
		return -1;
	}
	free(bytes);
	char previous[GS_STR_LEN];
	snprintf(previous, sizeof(previous), "%s", game->script);
	const char *wanted = gs_variable_text(&data->state, "_script");
	wanted = wanted != NULL ? wanted : "";
	const char *problem = NULL;
	if (strcmp(wanted, game->script) != 0 && !switch_script(game, wanted)) {
		problem = "chapter script is missing";
	} else if (data->header.script_hash != game->script_hash) {
		problem = relocate(game, data);
	} else if (data->event.type == GS_EV_SAY && data->state.call_depth == 0
		&& gs_find_say(game->program, data->event.text, data->state.pc - 1) != data->state.pc - 1) {
		/* The fingerprint covers main.3vs, not chapter scripts: a chapter updated since (lines
		   added before the saved one) has the saved line elsewhere (as 3DVN's load_slot). */
		problem = relocate(game, data);
	}
	if (problem == NULL && !gs_state_valid(game->program, &data->state)) problem = "save file is damaged";
	if (problem != NULL) {
		if (strcmp(previous, game->script) != 0) switch_script(game, previous);
		snprintf(error, size, "%s", problem);
		free(data);
		return -1;
	}
	game->state = data->state;
	game->scene = data->scene;
	game->event = data->event;
	game->backlog = data->backlog;
	free(data);
	globals_load(game);
	globals_apply(game);
	return 0;
}
