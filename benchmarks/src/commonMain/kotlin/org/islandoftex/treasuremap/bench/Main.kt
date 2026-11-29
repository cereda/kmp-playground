// SPDX-License-Identifier: BSD-3-Clause
package org.islandoftex.treasuremap.bench

/** The entry point: parse and go. `--help` prints the usage text instead. */
fun main(args: Array<String>) {
    if (args.any { it == "--help" || it == "-h" }) {
        println(USAGE)
        return
    }
    val cfg = parseArgs(args)
    runBlockingPlatform { runBench(cfg) }
}

/** The `--help` text: every option the harness knows, with its default. */
const val USAGE = """TreasureMap benchmark harness

  --records=N      records in the main data set                    (default 1000000)
  --value-size=N   bytes per value                                  (default 100)
  --reads=N        operations per read/update scenario              (default 200000)
  --docs=N         typed documents in the collection scenarios      (default 100000)
  --readers=N      concurrent readers in the parallel-read scenario (default 8)
  --random         incompressible random values (default: text-like, compressible)
  --dir=PATH       parent directory for the databases               (default: the system temp dir)
  --keep           do not delete the databases afterwards
  --memtable-mb=N  memtable size in MiB                             (default: the library's, 8)
  --cache-mb=N     block cache size in MiB                          (default 64; 0 disables it)
  --compaction-threads=N  compactions allowed to run at once        (default: the library's, 2)
  --key-order=random  load keys scattered over the whole range instead of ascending (every key still appears once)
  --durability=power  Durability.PowerLoss (fsync per commit) for every database in the run
  --block-kb=N     table block size in KiB                          (default: the library's, 4)
  --max-frozen=N   frozen memtables allowed to wait for a flush     (default: the library's, 4)
  --storage=file   run every database in ONE portable file instead of a directory of files
  --repeat=N       run the read measurements N times and report the median      (default 1; try 5)
  --read-handles=N handles each table rotates its block reads over  (default: the library's, 4)
  --only=a,b,c     run only these scenarios: switch,load,read,scan,update,compact,reopen,write,typed,
                   planner,compression,scale,tablewrite,durability,typedparts,daflkt,generate
                   (scale, tablewrite, durability, typedparts, daflkt and generate are opt-in: they only run when
                   named, e.g. --only=scale --records=10000000)

Run:  ./gradlew -Pbench :benchmarks:jvmRun --args="--records=500000"
"""
