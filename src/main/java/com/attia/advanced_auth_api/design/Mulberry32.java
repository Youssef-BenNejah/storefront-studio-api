package com.attia.advanced_auth_api.design;

import java.util.List;

/** Port of {@code lib/random/seeded.ts}: identical sequences for identical seeds on both sides. */
public final class Mulberry32 {
	private int value;

	public Mulberry32(long seed) {
		this.value = (int) seed;
	}

	/** @return a double in {@code [0, 1)} */
	public double next() {
		value += 0x6d2b79f5;
		int t = value;
		t = (t ^ (t >>> 15)) * (t | 1);
		t ^= t + (t ^ (t >>> 7)) * (t | 61);
		return ((t ^ (t >>> 14)) & 0xFFFFFFFFL) / 4294967296.0;
	}

	public <T> T pick(List<T> values) {
		return values.get((int) Math.floor(next() * values.size()));
	}

	@SafeVarargs
	public final <T> T pick(T... values) {
		return values[(int) Math.floor(next() * values.length)];
	}
}
