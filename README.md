# Edit the Universe

A galaxy of 800,000 stars turns on the screen. Next to it is the Java method that holds it together:

```java
float gravity(float mass, float r) {
    return mass / (r * r);
}
```

Change it, press ⌘ Enter, and the galaxy obeys the new law about 65 milliseconds later. Nothing restarts, and no star is lost.

![Newton's law, one with r * r * r, one with sin(r), and a black hole](media/laws.jpg)

With a language model, you do not even need the Java. Type a wish, such as "make gravity beat like a heart", and the model writes the method into the editor, letter by letter. Then the galaxy obeys. The model runs in the same Java process, on the same GPU, and nothing leaves your computer. See [Wishes](#wishes).

![The wish for a huge black hole, and the Java that the model wrote for it](media/wish.jpg)

Then press **Send a galaxy**. 400,000 more stars fall in from the side. The two swing around each other, pull long tails out of each other, come back, and are almost one galaxy after two minutes. Nothing of that is scripted: it is what your method does to the stars. You can change it in the middle.

![Two galaxies meet, pass each other, and leave tails of stars behind](media/collision.jpg)

## Run it

With [JBang](https://www.jbang.dev), without cloning anything:

```bash
jbang universe@kotselidis/edit-the-universe
```

Or from a clone:

```bash
git clone https://github.com/kotselidis/edit-the-universe && cd edit-the-universe
jbang universe
```

When it is ready, the terminal says so: open http://localhost:8120. JBang fetches JDK 25 if you do not have it, and TornadoVM comes from Maven Central; there is no SDK to install. `./run.sh` builds with Maven instead, and runs the tests.

To end it, close the page: a few seconds later the server stops too. Ctrl+C in the terminal works as well, and `KEEP=true` keeps the server running without a page.

`PORT` changes the port, `STARS` the number of stars in both galaxies (1,200,000), and `GPU_MEMORY` how much memory the GPU may use at most (20GB; without wishes it needs far less). `MODEL` is the file for [wishes](#wishes), which you can also choose in the page.

It has only been run on an Apple M4 Pro, through Metal. The CUDA driver for Linux and NVIDIA is included and not tested.

## Wishes

[jitLLM](https://github.com/beehive-lab/jitllm) runs the model. The demo does not download one, so get a GGUF file first:

- **Recommended:** [Qwen4 35B-A3B, IQ4_XS](https://huggingface.co/unsloth/Qwen4-35B-A3B-GGUF/tree/main/UD-IQ4_XS), 32 GB in two files. Keep both in one folder. It has been tested on a Mac with 48 GB of memory.
- **For smaller computers:** [Qwen3 4B, Q4_K_M](https://huggingface.co/unsloth/Qwen3-4B-GGUF/blob/main/Qwen3-4B-Q4_K_M.gguf), 2.5 GB.

Then start the demo, paste the path of the file into the page (of the first one, if there are two), and press **Use this model**. The browser remembers the path for the next time. Without a model, everything else works.

To load it right at the start, set `MODEL`, or put the line `MODEL=/path/to/the/file.gguf` into a file named `.env` in the folder where you start it:

```bash
MODEL=~/models/Qwen4-35B-A3B-UD-IQ4_XS-00001-of-00002.gguf jbang universe
```

![The page asks for a model, and says which one is recommended](media/model.jpg)

Some wishes to begin with, which the page also offers as buttons:

- Make gravity beat like a heart
- Tear the galaxy into rings
- Put a huge black hole in the middle
- Push everything apart
- Turn gravity off far away from the middle

The model needs about half a minute to get ready. It remembers the conversation, so "twice as fast" or "the same, but with a black hole" work, and it sees what you typed yourself. If its law does not compile, it hears why and tries again, three times at most. After about 60 wishes it starts a new conversation, which takes some 25 seconds.

Wishes were judged by measuring the law or the stars, not by looking. The first number is for wishes that the instructions were not tuned on:

| Model | Files | Came true | From the wish to the law |
|---|---|---|---|
| Qwen4 35B-A3B, IQ4_XS | 32 GB | 19 of 20, and 25 of 30 others | 2 to 6 s, sometimes 9 |
| Qwen3 4B, Q4_K_M | 2.5 GB | 16 of 20 | about 2 s |

With Qwen4, the engine drew 55 to 58 pictures a second while the model wrote, also during the collision. With Qwen3 4B it drew about 53. Both were measured on a Mac with 48 GB of memory. What it gets wrong is mostly how much: "gently" can turn out violent.

## Things to try

| | |
|---|---|
| `mass / (r * r * r)` | gravity gets weak too soon, and the arms drift away |
| `-mass / (r * r)` | everything is pushed apart |
| `mass * sin(r)` | gravity that pulls and pushes in turns |
| `r > 4 ? 0 : mass / (r * r)` | gravity ends at some distance |
| `return 0.5;` in `blackHole()` | a black hole, at most 2 |

Drag to look around, scroll to come closer. **Put me behind it** places your camera's picture behind the black hole, which bends it. The picture goes from the browser to the Java process on the same computer, and no further.

A law may also know the `time` in seconds since it began: `float gravity(float mass, float r, float time)`, and then `mass / (r * r) * sin(3 * time)`.

You can use `sqrt`, `sin`, `cos`, `exp`, `abs`, `pow`, `min`, `max`, `if`, variables and methods of your own. If a law does not compile, the page says which line is wrong, and the old law stays in force.

## How it works

1. javac compiles the text in memory, inside the running program.
2. TornadoVM compiles the new class into a kernel for the GPU. Both happen on a second thread, while the old universe goes on.
3. The stars move over to the new kernel between two pictures.

On an Apple M4 Pro with 16 GPU cores, at 1280 x 720:

| | |
|---|---|
| Pictures a second during the collision, 1.2 million stars | about 90 |
| The same with the black hole | about 80 |
| Of these, the browser that it was tested in shows | about 60, 74 with one galaxy, and 51 to 54 while a wish is written |
| From the text to the first picture under the new law, 200 times | about 65 ms in the middle, 97 ms at worst |

## What is real, and what is not

- Every star feels 1,024 heavy bodies under your law, not all the other stars. That is more than a billion pulls for each picture.
- Light around the black hole follows the paths that general relativity gives for a hole that does not spin. The hole is far too big for its galaxy, and the size of the hole changes only the light, not the pull.
- The second galaxy starts at a chosen place and speed. From then on, only the law moves it. It begins as Newton would have it, whatever law is in force.
- The black hole sits in the heart of the first galaxy. The second one has none.
- Only light from behind the hole is bent, and all of it as if it came from one distance.
- The gas around the hole is painted on. It is brighter where it moves towards you, as it should be.

## Safety

This program runs code that somebody types, or that a language model writes. It listens only on this computer, refuses other web pages, and lets only arithmetic through: no loops, no other classes, no text. See [Law](src/main/java/demo/universe/Law.java) and [Door](src/main/java/demo/universe/Door.java).
