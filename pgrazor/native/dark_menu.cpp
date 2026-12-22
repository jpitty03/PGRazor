#include "dark_menu.h"
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <dlfcn.h>
#include <elf.h>
#include <link.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>

namespace {
std::atomic<bool> wanted{false}, broken{false};
std::atomic<const char *> problem{nullptr};
using Swap = EGLBoolean (*)(EGLDisplay, EGLSurface);
std::atomic<Swap> game_swap{nullptr};
constexpr float kFadeMs = 140;

void fail(const char *why) { broken.store(true); problem.store(why); }

// ---- OpenGL functions, looked up so that the library has no new dependency
#define PGR_GL(X) \
  X(ActiveTexture) X(AttachShader) X(BindFramebuffer) X(BindSampler) X(BindTexture) X(BindVertexArray) X(ColorMask) \
  X(CompileShader) X(CopyTexSubImage2D) X(CreateProgram) X(CreateShader) X(DeleteShader) X(DeleteTextures) X(Disable) \
  X(DrawArrays) X(Enable) X(GenTextures) X(GenVertexArrays) X(GenerateMipmap) X(GetBooleanv) X(GetError) \
  X(GetFramebufferAttachmentParameteriv) X(GetIntegerv) X(GetProgramiv) X(GetUniformLocation) X(IsEnabled) X(LinkProgram) \
  X(ShaderSource) X(TexParameteri) X(TexStorage2D) X(Uniform1f) X(Uniform1i) X(UseProgram) X(Viewport)
struct Gl {
#define PGR_FIELD(name) decltype(&::gl##name) name;
  PGR_GL(PGR_FIELD)
#undef PGR_FIELD
} gl{};
decltype(&::eglGetCurrentContext) current_context;
decltype(&::eglGetCurrentSurface) current_surface;
decltype(&::eglQuerySurface) query_surface;

bool load_gl() {
  void *gles = dlopen("libGLESv3.so", RTLD_NOW), *egl = dlopen("libEGL.so", RTLD_NOW);
  if (!gles) gles = dlopen("libGLESv2.so", RTLD_NOW);
  if (!gles || !egl) return false;
#define PGR_LOAD(name) if (!(gl.name = reinterpret_cast<decltype(gl.name)>(dlsym(gles, "gl" #name)))) return false;
  PGR_GL(PGR_LOAD)
#undef PGR_LOAD
  current_context = reinterpret_cast<decltype(current_context)>(dlsym(egl, "eglGetCurrentContext"));
  current_surface = reinterpret_cast<decltype(current_surface)>(dlsym(egl, "eglGetCurrentSurface"));
  query_surface = reinterpret_cast<decltype(query_surface)>(dlsym(egl, "eglQuerySurface"));
  return current_context && current_surface && query_surface;
}

const char *kVertex = R"(#version 300 es
void main() { gl_Position = vec4(float((gl_VertexID & 1) << 2) - 1., float((gl_VertexID & 2) << 1) - 1., 0., 1.); })";

// c + (1 - max - min) mirrors the lightness and keeps hue and colour strength. How much of it a pixel gets depends
// on how pale its surroundings are (smaller copies of the frame): text on a page turns light with its page, but
// white text on a coloured button and the dark eyes of a Pokemon stay.
const char *kFragment = R"(#version 300 es
precision highp float;
uniform sampler2D frame; uniform float strength, zoom; uniform int linear_light;
out vec4 color;
vec3 shown(vec3 c) { return linear_light == 1 ? pow(max(c, 0.), vec3(1. / 2.2)) : c; }
float pale(float lod) {
  vec3 c = shown(textureLod(frame, gl_FragCoord.xy / vec2(textureSize(frame, 0)), lod + zoom).rgb);
  float high = max(c.r, max(c.g, c.b)), low = min(c.r, min(c.g, c.b));
  return smoothstep(.60, .80, (high + low) * .5) * (1. - smoothstep(.24, .42, high - low));
}
void main() {
  vec3 c = shown(texelFetch(frame, ivec2(gl_FragCoord.xy), 0).rgb);
  float high = max(c.r, max(c.g, c.b)), low = min(c.r, min(c.g, c.b));
  float colour = high - low, light = (high + low) * .5, bright = step(.5, light);
  float page = max(pale(3.), pale(5.));
  // Skin and other red-leaning light colours stay; a clear light colour is only dimmed.
  float skin = smoothstep(.02, .08, c.r - c.g) * step(.45, light);
  float amount = strength * mix(pale(4.), page, bright) * (1. - bright * smoothstep(.16, .36, colour)) * (1. - skin);
  float dim = strength * page * bright * smoothstep(.16, .30, colour) * (1. - smoothstep(.45, .60, colour))
      * smoothstep(.55, .85, light) * (1. - skin);
  c += amount * (1. - high - low);
  c = mix(c, c * .88 + .09, amount) * (1. - .55 * dim);
  color = vec4(linear_light == 1 ? pow(max(c, 0.), vec3(2.2)) : c, 1.);
})";

// ---- one OpenGL context's objects; used on the drawing thread only
EGLContext made_for = EGL_NO_CONTEXT;
GLuint program, vertices, picture;
GLint at_strength, at_zoom, at_linear;
int width, height;
bool srgb;
float shown_strength;
uint64_t last_frame;

uint64_t clock_ms() { timespec t{}; clock_gettime(CLOCK_MONOTONIC, &t); return uint64_t(t.tv_sec) * 1000 + t.tv_nsec / 1000000; }

GLuint shader(GLenum kind, const char *source) {
  GLuint s = gl.CreateShader(kind);
  gl.ShaderSource(s, 1, &source, nullptr); gl.CompileShader(s);
  return s;
}

bool make_program() {
  const GLuint v = shader(GL_VERTEX_SHADER, kVertex), f = shader(GL_FRAGMENT_SHADER, kFragment);
  program = gl.CreateProgram();
  gl.AttachShader(program, v); gl.AttachShader(program, f); gl.LinkProgram(program);
  gl.DeleteShader(v); gl.DeleteShader(f);
  GLint linked = 0; gl.GetProgramiv(program, GL_LINK_STATUS, &linked);
  if (!linked) return false;
  at_strength = gl.GetUniformLocation(program, "strength"); at_zoom = gl.GetUniformLocation(program, "zoom");
  at_linear = gl.GetUniformLocation(program, "linear_light");
  gl.GenVertexArrays(1, &vertices);
  return true;
}

// Needs the window's framebuffer bound and texture unit 0 active.
void make_picture(int w, int h) {
  if (picture) gl.DeleteTextures(1, &picture);
  GLint encoding = 0, red = 0, alpha = 0;
  gl.GetFramebufferAttachmentParameteriv(GL_READ_FRAMEBUFFER, GL_BACK, GL_FRAMEBUFFER_ATTACHMENT_COLOR_ENCODING, &encoding);
  gl.GetIntegerv(GL_RED_BITS, &red); gl.GetIntegerv(GL_ALPHA_BITS, &alpha);
  srgb = encoding == GL_SRGB;
  const GLenum format = srgb ? GL_SRGB8_ALPHA8 : red < 8 ? GL_RGB565 : alpha ? GL_RGBA8 : GL_RGB8;
  gl.GenTextures(1, &picture); gl.BindTexture(GL_TEXTURE_2D, picture);
  gl.TexStorage2D(GL_TEXTURE_2D, 1 + int(std::log2(float(std::max(w, h)))), format, w, h);
  gl.TexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
  gl.TexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
  gl.TexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
  gl.TexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
  width = w; height = h;
}

// Unity remembers the state it set, so everything changed here goes back to what it was.
struct Saved {
  static constexpr GLenum kSwitches[] = {GL_BLEND, GL_CULL_FACE, GL_DEPTH_TEST, GL_STENCIL_TEST, GL_SCISSOR_TEST,
                                         GL_SAMPLE_ALPHA_TO_COVERAGE, GL_SAMPLE_COVERAGE, GL_RASTERIZER_DISCARD};
  GLint program, vertices, unit, texture, sampler, draw, read, view[4];
  GLboolean mask[4], on[sizeof(kSwitches) / sizeof(*kSwitches)];
  Saved() {
    gl.GetIntegerv(GL_CURRENT_PROGRAM, &program); gl.GetIntegerv(GL_VERTEX_ARRAY_BINDING, &vertices);
    gl.GetIntegerv(GL_ACTIVE_TEXTURE, &unit); gl.ActiveTexture(GL_TEXTURE0);
    gl.GetIntegerv(GL_TEXTURE_BINDING_2D, &texture); gl.GetIntegerv(GL_SAMPLER_BINDING, &sampler);
    gl.GetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &draw); gl.GetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &read);
    gl.GetIntegerv(GL_VIEWPORT, view); gl.GetBooleanv(GL_COLOR_WRITEMASK, mask);
    int i = 0;
    for (GLenum name : kSwitches) if ((on[i++] = gl.IsEnabled(name))) gl.Disable(name);
  }
  ~Saved() {
    int i = 0;
    for (GLenum name : kSwitches) if (on[i++]) gl.Enable(name);
    gl.ColorMask(mask[0], mask[1], mask[2], mask[3]); gl.Viewport(view[0], view[1], view[2], view[3]);
    gl.BindFramebuffer(GL_READ_FRAMEBUFFER, read); gl.BindFramebuffer(GL_DRAW_FRAMEBUFFER, draw);
    gl.BindSampler(0, sampler); gl.BindTexture(GL_TEXTURE_2D, texture); gl.ActiveTexture(unit);
    gl.BindVertexArray(vertices); gl.UseProgram(program);
  }
};

void darken(EGLDisplay display, EGLSurface surface) {
  const EGLContext context = current_context();
  EGLint w = 0, h = 0;
  if (context == EGL_NO_CONTEXT || current_surface(EGL_DRAW) != surface || !query_surface(display, surface, EGL_WIDTH, &w) ||
      !query_surface(display, surface, EGL_HEIGHT, &h) || w < 16 || h < 16) return;
  Saved saved;
  for (int i = 0; i < 8 && gl.GetError() != GL_NO_ERROR; ++i) {}
  if (made_for != context) {             // the old objects went away with the old context
    made_for = context; picture = 0; width = height = 0;
    if (!make_program()) { fail("the phone refused the drawing program"); return; }
  }
  gl.BindFramebuffer(GL_FRAMEBUFFER, 0);
  gl.BindSampler(0, 0);
  if (w != width || h != height) make_picture(w, h); else gl.BindTexture(GL_TEXTURE_2D, picture);
  gl.CopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 0, 0, w, h);
  gl.GenerateMipmap(GL_TEXTURE_2D);
  if (gl.GetError() != GL_NO_ERROR) { fail("the phone does not let PGRazor read the picture"); return; }
  gl.UseProgram(program); gl.BindVertexArray(vertices); gl.Viewport(0, 0, w, h);
  gl.ColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
  gl.Uniform1f(at_strength, shown_strength); gl.Uniform1f(at_zoom, std::log2(float(std::min(w, h)) / 900.f));
  gl.Uniform1i(at_linear, srgb);
  gl.DrawArrays(GL_TRIANGLES, 0, 3);
  if (gl.GetError() != GL_NO_ERROR) fail("the drawing step failed");
}

EGLBoolean swap(EGLDisplay display, EGLSurface surface) {
  if (!broken.load(std::memory_order_relaxed)) {
    // It fades in; back on the map it stops at once.
    if (!wanted.load(std::memory_order_relaxed)) shown_strength = 0;
    else {
      const uint64_t now = clock_ms();
      const uint64_t step = shown_strength > 0 ? std::min<uint64_t>(now - last_frame, 50) : 16;
      last_frame = now;
      shown_strength = std::min(1.f, shown_strength + float(step) / kFadeMs);
      darken(display, surface);
    }
  }
  return game_swap.load(std::memory_order_acquire)(display, surface);
}

// ---- the entry for eglSwapBuffers in libunity.so's import table
void **find_entry() {
  void **found = nullptr;
  dl_iterate_phdr([](dl_phdr_info *info, size_t, void *raw) -> int {
    const char *name = info->dlpi_name ? std::strrchr(info->dlpi_name, '/') : nullptr;
    name = name ? name + 1 : info->dlpi_name;
    if (!name || std::strcmp(name, "libunity.so")) return 0;
    const auto at = [&](uintptr_t address) { return address < info->dlpi_addr ? address + info->dlpi_addr : address; };
    const ElfW(Dyn) *dynamic = nullptr;
    for (int i = 0; i < info->dlpi_phnum; ++i)
      if (info->dlpi_phdr[i].p_type == PT_DYNAMIC)
        dynamic = reinterpret_cast<const ElfW(Dyn) *>(info->dlpi_addr + info->dlpi_phdr[i].p_vaddr);
    if (!dynamic) return 1;
    const ElfW(Sym) *symbols = nullptr; const char *names = nullptr; const ElfW(Rela) *imports = nullptr; size_t count = 0;
    for (; dynamic->d_tag != DT_NULL; ++dynamic) switch (dynamic->d_tag) {
      case DT_SYMTAB: symbols = reinterpret_cast<const ElfW(Sym) *>(at(dynamic->d_un.d_ptr)); break;
      case DT_STRTAB: names = reinterpret_cast<const char *>(at(dynamic->d_un.d_ptr)); break;
      case DT_JMPREL: imports = reinterpret_cast<const ElfW(Rela) *>(at(dynamic->d_un.d_ptr)); break;
      case DT_PLTRELSZ: count = dynamic->d_un.d_val / sizeof(ElfW(Rela)); break;
      default: break;
    }
    if (!symbols || !names || !imports) return 1;
    for (size_t i = 0; i < count; ++i)
      if (!std::strcmp(names + symbols[ELF64_R_SYM(imports[i].r_info)].st_name, "eglSwapBuffers"))
        *static_cast<void ***>(raw) = reinterpret_cast<void **>(info->dlpi_addr + imports[i].r_offset);
    return 1;
  }, &found);
  return found;
}

bool install() {
  if (!load_gl()) { fail("OpenGL ES 3 is missing"); return false; }
  void **entry = find_entry();
  if (!entry || !*entry) { fail("the game's drawing call was not found"); return false; }
  const uintptr_t size = uintptr_t(sysconf(_SC_PAGESIZE)), page = reinterpret_cast<uintptr_t>(entry) & ~(size - 1);
  if (mprotect(reinterpret_cast<void *>(page), size, PROT_READ | PROT_WRITE)) { fail("the game's import table is locked"); return false; }
  game_swap.store(reinterpret_cast<Swap>(*entry), std::memory_order_release);
  __atomic_store_n(entry, reinterpret_cast<void *>(&swap), __ATOMIC_RELEASE);
  mprotect(reinterpret_cast<void *>(page), size, PROT_READ);
  return true;
}
}  // namespace

// Called from one thread only (the shared tick).
void pgr_dark_menu_set(bool on) {
  static bool installed = false;
  if (on && !installed && !broken.load()) installed = install();
  wanted.store(on && installed, std::memory_order_relaxed);
}

const char *pgr_dark_menu_problem() { return problem.exchange(nullptr); }
