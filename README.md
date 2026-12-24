# Ask the City

A year of New York by taxi, 43 million trips. Ask in your own words: "late airport trips with big tips". The city lights up, and tells you.

It is all Java, in one process. A language model turns your question into a filter; it runs in [jitLLM](https://github.com/beehive-lab/jitllm), through [Quarkus LangChain4j](https://docs.quarkiverse.io/quarkus-langchain4j/dev/). A [TornadoVM](https://github.com/beehive-lab/TornadoVM) kernel then looks at every trip.
Both are on the GPU of your own computer. **The model never sees a trip, and no number comes from it.**

![Three questions; each time the map of New York lights up and the answer appears](media/ask-the-city.gif)

[The same as a video](media/ask-the-city.mp4)

## Run it

With [JBang](https://www.jbang.dev), without cloning anything:

```bash
jbang city@mikepapadim/ask-the-city
```

Or from a clone:

```bash
git clone https://github.com/mikepapadim/ask-the-city && cd ask-the-city
jbang city
```

Then open http://localhost:8098.

**The first start downloads 5.1 GB:** the language model, 4.3 GB, to `~/.langchain4j/models`, and the trips, 0.85 GB, to `~/.cache/ask-the-city`. The newest month comes first, and you can ask as soon as it is there. `-Dcity.months=2` loads fewer.

You need Linux x86-64, an NVIDIA GPU with 8 GB of free memory and its driver, and the CUDA toolkit 12.6 or newer. JBang fetches JDK 25 if you do not have it. TornadoVM comes from Maven Central; there is no SDK to install.

**Mac:** the Metal driver for Apple silicon is included, but nobody has run this demo on a Mac yet. [MAC_TESTING.md](MAC_TESTING.md) lists what is left to test.

`PORT` changes the port. The server listens on localhost only. Your questions stay on your computer.

### Start faster with Leyden

```bash
./run.sh
```

The first run builds the demo and records an [AOT cache](https://openjdk.org/jeps/514). Later runs start from that cache. It needs JDK 25 on the `PATH` or in `JAVA_HOME`. `./run.sh --plain` starts without the cache.

| Median of 5 starts, RTX 4090, JDK 25.0.2 | Without | With |
|---|---:|---:|
| The page answers | 0.72 s | 0.42 s |
| All 43 million trips are on the GPU | 3.04 s | 2.65 s |

This is with everything downloaded. The language model is ready a second or two later.

The kernels are still compiled for the GPU at each start; the cache does not cover them.

## Try

1. **"Where do people go on Friday nights?"**
2. **"Late airport trips with big tips"**, and then take a part of the question away: press the x behind **10 pm to 5 am**.
3. **"How fast are taxis in Midtown at rush hour?"** A bicycle is faster.
4. **Click a part of the city** to see only its trips. Drag to turn the map.
5. **Ask for something that is not there**, such as the weather. It searches what it can, and shows on the page what it searched for.
6. **Show the code.**

## How it works

```
question ─> language model (jitLLM) ─> filter ─> checked ─> kernel (TornadoVM), 43 million trips ─> sums for 263 zones ─> map
                                                                                                  └─> facts ─> language model ─> one sentence ─> checked
```

1. **The model** is [Qwen3 4B](https://huggingface.co/Qwen/Qwen3-4B). [`Translator`](src/main/java/demo/city/Translator.java) is an interface with a prompt; Quarkus writes the rest. It answers with a line of JSON: places, hours, days, limits.
2. **It is not trusted.** [`Wish`](src/main/java/demo/city/Wish.java) throws away what your question does not mention, and reads the times itself. What is left is on the page, and you can remove any part.
3. **The kernel** in [`Search`](src/main/java/demo/city/Search.java) looks at every trip, for every question. There is no index and no database. It takes 1 to 3 ms for the whole year on an RTX 4090.
4. **The sentence** is written by the model from a short list of facts. A number that is not among the facts is a lie, and then the page shows the facts instead.
5. **The map** is WebGL, drawn from the city's own zones. Its height is the number you asked about, and the lights are the most frequent trips.

On an RTX 4090, a question takes about 0.3 s to understand, and the sentence is there after 0.65 s.

## How good is it?

[`tools`](tools) has 70 questions with the filter that each should give. It gets **63 of 70** right. The same questions were used to improve the instructions, so expect fewer for yours. The filter on the page shows you when it misunderstood.

```bash
node tools/questions.mjs    # with the demo running
```

## Tests

`./mvnw package` runs them. They compare the kernel with plain Java on made-up trips.

## Data and license

- The trips: [TLC Trip Record Data](https://www.nyc.gov/site/tlc/about/tlc-trip-record-data.page) of the New York City Taxi and Limousine Commission, yellow taxis, July 2025 to June 2026. They are downloaded from there, not part of this repository, under the [terms of use of nyc.gov](https://www.nyc.gov/home/terms-of-use.page). The city does not vouch for them. Trips without a zone, a plausible time or a fare are left out.
- The zones: from the same page, made simpler.
- The model: Apache License 2.0, [as GGUF by Unsloth](https://huggingface.co/unsloth/Qwen3-4B-GGUF). It is downloaded, not part of this repository.
- The code: [Apache License 2.0](LICENSE).

See also [jHive](https://github.com/mikepapadim/jhive), another demo with language models in Java.
