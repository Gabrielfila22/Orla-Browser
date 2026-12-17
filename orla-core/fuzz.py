"""Repeatable black-box differential fuzzing of the JNI exports (host-fuzz build)."""
import ctypes as c
import pathlib
import random
import sys

lib = c.CDLL(str(pathlib.Path(sys.argv[1]).resolve()))
def native(name, *types):
    fn = getattr(lib, 'Java_br_com_orla_browser_OrlaCore_' + name)
    fn.argtypes = [c.c_void_p, c.c_void_p, *types]
    fn.restype = c.c_int32
    return fn

i = c.c_int32
suspend = native('shouldSuspend', i, c.c_int64, i, i)
prompt = native('authorize', i, i, i)
address = native('allowAddress', i, i)
rng = random.Random(1138)
def val(bits=32):
    n = 1 << (bits-1)
    return rng.choice([rng.randrange(-n, n), rng.randrange(-2, 20), -n, n-1, 0])
for iteration in range(100_000):
    kind, ctx, denied = val(), rng.choice([7,val()]), val()
    expected = ctx == 7 and kind in (1,2,4,6,8,16) and 0 <= denied < 32 and not (kind & denied)
    assert prompt(None,None,kind,ctx,denied) == expected, iteration
    flags, port = rng.choice([3,val()]), val()
    assert address(None,None,flags,port) == (flags == 3 and (port == -1 or 0 < port < 65536)), iteration
    level, live, guard = rng.choice([0,1,2,val()]), val(), val()
    idle = rng.choice([val(64),rng.choice([30000,120000,600000])+rng.randrange(-2,3)])
    expected = guard == 0 and 0 <= level <= 2 and live > (6,3,1)[level] and idle >= (600000,120000,30000)[level]
    assert suspend(None,None,guard,idle,live,level) == expected, iteration
print("300000 JNI cases passed, seed=1138")
