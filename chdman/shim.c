/* Chamada bloqueada pelo seccomp do Android vira ENOSYS (a glibc usa a alternativa) em vez de matar o processo.
   Instalado antes de _start, pois a glibc já faz essas chamadas na inicialização. */
#include <signal.h>
#include <ucontext.h>
static void on_sigsys(int s, siginfo_t *i, void *u) { ((ucontext_t *)u)->uc_mcontext.regs[0] = -38; }
void shim_install(void) {
    struct { void *h; unsigned long flags; void *restorer; unsigned long mask; } a = { on_sigsys, SA_SIGINFO, 0, 0 };
    register long x8 asm("x8") = 134, x0 asm("x0") = SIGSYS, x1 asm("x1") = (long)&a, x2 asm("x2") = 0, x3 asm("x3") = 8;
    asm volatile("svc 0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
}
asm(".globl shim_start\nshim_start:\n mov x19, x0\n bl shim_install\n mov x0, x19\n mov x29, #0\n mov x30, #0\n b _start\n");
