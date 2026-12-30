#include <cstdlib>
extern const char build_version[];
const char build_version[] = "android";
const char *osd_getenv(const char *n) { return getenv(n); }
