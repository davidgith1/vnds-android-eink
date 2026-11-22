#ifndef VN3D_SESSION_H
#define VN3D_SESSION_H

/* A running 3DVN game without any drawing: the script VM plus what 3DVN's main.c keeps
   around it (scene, backlog, persistent g_* globals, the script fingerprint), so saves
   are the same files the 3DS / Wii U / PC versions read and write. */

#include "3dvn/gs.h"
#include "3dvn/savefile.h"

typedef struct Vn3d Vn3d;

/* game_dir: the game's folder (main.3vs ...); saves_dir: where <name>_<slot>.3vsav and
   <name>.3vglobal live. NULL on failure (error written to error[]). */
Vn3d *vn3d_open(const char *game_dir, const char *saves_dir, const char *name, char *error, size_t size);
void vn3d_close(Vn3d *game);

/* Runs to the next event the host must show (SAY, MENU, BG, SHOW, ... END, ERROR) and
   returns it; chapter switches are handled inside. Scene / backlog / globals are updated. */
const GsEvent *vn3d_next(Vn3d *game);
const GsEvent *vn3d_event(const Vn3d *game);   /* the current one (e.g. after a load) */
int vn3d_choose(Vn3d *game, int index);

/* Re-reads <name>.3vglobal (e.g. after a sync merged it) and combines it with the flags the
   running game holds: each flag keeps its highest value; the result goes to the game and file. */
void vn3d_reload_globals(Vn3d *game);

const Scene *vn3d_scene(const Vn3d *game);
const Backlog *vn3d_backlog(const Vn3d *game);
const char *vn3d_variable(const Vn3d *game, const char *name);   /* NULL if unset */
const char *vn3d_script(const Vn3d *game);                       /* "" = main.3vs */
int vn3d_pc(const Vn3d *game);

/* Saves / loads a slot file. 0 on success; otherwise a message in error[]. */
int vn3d_save(Vn3d *game, const char *path, const char *preview, char *error, size_t size);
int vn3d_load(Vn3d *game, const char *path, char *error, size_t size);

#endif
