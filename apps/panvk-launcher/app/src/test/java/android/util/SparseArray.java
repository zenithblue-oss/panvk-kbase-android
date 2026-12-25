package android.util;

import java.util.HashMap;

/** Stands in for the class of Android, which only throws in JVM tests. Only what the X server uses for its resources. */
public class SparseArray<E> {
    private final HashMap<Integer, E> map = new HashMap<>();

    public E get(int key) { return map.get(key); }
    public void put(int key, E value) { map.put(key, value); }
    public void remove(int key) { map.remove(key); }
    public int indexOfKey(int key) { return map.containsKey(key) ? 0 : -1; }
}
