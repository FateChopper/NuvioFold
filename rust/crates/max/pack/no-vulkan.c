/* Stands in for vulkan-1.dll on a Windows without a Vulkan driver, where libmpv would not even open. It says that
   there is no such driver, and the video is drawn with OpenGL, as everywhere. */
typedef int result;
enum { NO_DRIVER = -9 };
#define GIVE __declspec(dllexport)
GIVE void *__stdcall vkGetInstanceProcAddr(void *instance, const char *name) { (void)instance; (void)name; return 0; }
GIVE result __stdcall vkEnumeratePhysicalDevices(void *a, void *b, void *c) { (void)a; (void)b; (void)c; return NO_DRIVER; }
GIVE result __stdcall vkCreateDisplayPlaneSurfaceKHR(void *a, void *b, void *c, void *d) { (void)a; (void)b; (void)c; (void)d; return NO_DRIVER; }
GIVE result __stdcall vkGetDisplayModePropertiesKHR(void *a, unsigned long long b, void *c, void *d) { (void)a; (void)b; (void)c; (void)d; return NO_DRIVER; }
GIVE result __stdcall vkGetDisplayPlaneSupportedDisplaysKHR(void *a, unsigned b, void *c, void *d) { (void)a; (void)b; (void)c; (void)d; return NO_DRIVER; }
GIVE result __stdcall vkGetPhysicalDeviceDisplayPlanePropertiesKHR(void *a, void *b, void *c) { (void)a; (void)b; (void)c; return NO_DRIVER; }
GIVE result __stdcall vkGetPhysicalDeviceDisplayPropertiesKHR(void *a, void *b, void *c) { (void)a; (void)b; (void)c; return NO_DRIVER; }
GIVE void __stdcall vkGetPhysicalDeviceProperties(void *a, void *b) { (void)a; (void)b; }
GIVE void __stdcall vkGetPhysicalDeviceProperties2(void *a, void *b) { (void)a; (void)b; }
GIVE void __stdcall vkGetPhysicalDeviceQueueFamilyProperties2(void *a, unsigned *count, void *b) { (void)a; (void)b; *count = 0; }
