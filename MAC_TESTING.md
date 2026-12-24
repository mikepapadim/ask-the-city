# Left to test on a Mac

The demo was built and tested on Linux with CUDA. The Metal driver (`tornado-drivers-metal`) is on the class path,
and TornadoVM should pick Metal by itself, but **none of this has run on a Mac**. It runs a language model with 4 billion weights in jitLLM, and a search over 43 million trips as TornadoVM kernels.

You need Apple silicon, JDK 25 (arm64), and 16 GB of free memory.

The first start downloads 5.1 GB.

```bash
git clone https://github.com/mikepapadim/ask-the-city && cd ask-the-city
uname -m                                   # arm64
java -XshowSettings:properties -version 2>&1 | grep -E 'os.arch|java.specification.version'   # aarch64 and 25
unset TORNADOVM_HOME
```

## Checklist

- [ ] **1. Metal is picked.** `./run.sh --plain` ends with `the language model is ready after ... ms`.
      If it says CPU, or reports an error, stop here and report it. Ctrl+C stops the server.
- [ ] **2. It works.** Open http://localhost:8098. Ask where people go on Friday nights. The page must say 1,824,573 trips, with the East Village first (89,796).
- [ ] **3. The tests pass.** `./mvnw package`: 4 tests, 0 failures. One of them compares the GPU with plain Java.
- [ ] **4. JBang works.** `jbang city`, then step 2 again.
- [ ] **5. Leyden works.** `./run.sh --rebuild` prints `Recording the AOT cache, once`, then starts. Stop it and run `./run.sh`: it starts without
      recording. There must be no `[error][aot]` line.
- [ ] **6. Times.** Fill in the table from the log and from the page.

| | `./run.sh --plain` | `./run.sh` |
|---|---|---|
| Quarkus started in | | |
| Ready on the GPU after | | |
| Time on the page (ms) | | |

## If something fails

Open an issue with:

- the Mac's chip and macOS version (`sysctl -n machdep.cpu.brand_string; sw_vers`), and `java -version`
- the whole output of the command, and `target/quarkus-app/recording.log` for step 5
- a screenshot for step 2

When all of it passes, change the Mac note in the README and delete this file.
