package dev.jiuqian.omni;

/**
 * A single server-side hand-off. A non-empty parcel is exclusively owned by
 * its source relay, not also by an inventory. No simulated object is delivered.
 * Ports must obey Forge simulation and return-remainder contracts.
 */
final class Dispatch<T> {
    interface Port<T> {
        T peek(int limit);
        int space(T offer, int limit);
        T take(int limit);
        T send(T parcel);
        boolean matches(T sample, T extracted);
        int count(T stack);
        void retain(T stack);
    }

    static <T> int once(Port<T> port, T buffered, int limit) {
        return once(port,buffered,limit,0);
    }

    static <T> int once(Port<T> port,T buffered,int limit,int batch) {
        if (limit <= 0) return 0;
        boolean fresh = port.count(buffered) == 0;
        T offer = fresh ? port.peek(limit) : buffered;
        int size = port.count(offer);
        if (size <= 0 || size > limit) return 0;
        int room = Math.min(size, port.space(offer, size));
        if (room <= 0 || (fresh && room < batch)) return 0;
        T actual = fresh ? port.take(room) : buffered;
        int amount = port.count(actual);
        if (amount <= 0) return 0;
        if (fresh) {
            port.retain(actual);
            if (amount > room || !port.matches(offer, actual)) return 0;
        }
        T rest = port.send(actual);
        port.retain(rest);
        return amount - port.count(rest);
    }
}
