package com.vanadium.render.backend;

/** Each mapped view releases exactly one reference to its persistently mapped buffer. */
public final class PersistentUnmap implements Runnable {
	public interface Owner {
		void vanadium$decMapRef();
	}

	private Owner owner;

	public PersistentUnmap(Owner owner) {
		this.owner = owner;
	}

	@Override
	public synchronized void run() {
		Owner buffer = owner;
		if (buffer != null) {
			owner = null;
			buffer.vanadium$decMapRef();
		}
	}
}
