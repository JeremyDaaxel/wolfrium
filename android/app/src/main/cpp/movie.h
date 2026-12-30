#include <stdint.h>
typedef struct Movie Movie;
/** info: width, height, length in milliseconds, 1 when it has sound, microseconds of a frame. NULL when the file is not a video it knows. */
Movie *movie_open(const char *path, int info[5]);
void movie_close(Movie *m);
double movie_next(Movie *m);
int movie_seek(Movie *m, int ms);
int movie_pixels(Movie *m, uint8_t *out, int stride, int width, int height);
int movie_sound(const char *path, const char *wav, volatile int *stop);
