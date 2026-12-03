all: re2 test bench plot

re2: lib/libre2_c.so

lib/libre2_c.so: lib/re2_c.cpp
	g++ -shared -fPIC -O2 -o $@ $< -lre2

repl:
	scala repl .

test:
	scala test .

bench:
	scala run --power --jmh . -- -rf csv 2>&1 | tee .zlog

# Benchmark library versions side by side in one run, then diff each engine's
# versions into plots/Diff_*.html.  A plain name is the project.scala version:
#   make bench-versions ENGINES=Joni,Joni@2.2.12,Re2J,Re2J@1.9 [JMH_ARGS="-p index=6,10,14"]
bench-versions:
	mkdir -p .runs
	scala run --power --jmh . -- -rf csv -rff .runs/versions.csv -p factoryName=$(ENGINES) $(JMH_ARGS) 2>&1 | tee .zlog
	echo 'worldofregex.RunDiff.compareVersions(".runs/versions.csv")' | scala repl .

# For what can't share a JVM (e.g. a JVM upgrade): benchmark one engine (or all,
# without ENGINE) into .runs/<name>/, leaving jmh-result.csv alone.  Run once,
# make the change, run again, then make compare.
bench-snapshot:
	mkdir -p .runs
	scala run --power --jmh . -- -rf csv -rff .runs/latest.csv $(if $(ENGINE),-p factoryName=$(ENGINE)) 2>&1 | tee .zlog
	echo 'worldofregex.RunSnapshot.save(".runs/latest.csv", "$(ENGINE)")' | scala repl .

# Diff the two most recent snapshots for ENGINE -> plots/Diff_<old>_vs_<new>.html
compare:
	echo 'worldofregex.RunDiff.compareLatest("$(ENGINE)")' | scala repl .

plot:
	echo "worldofregex.Graph.plot()" | scala repl .

