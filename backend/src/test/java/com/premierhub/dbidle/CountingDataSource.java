package com.premierhub.dbidle;

import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Counts every database touch: each connection taken from the pool, and each statement prepared on it. Can be
 * switched to fail like an unreachable database.
 */
public class CountingDataSource extends DelegatingDataSource {
    private final AtomicInteger connections = new AtomicInteger();
    private final AtomicInteger statements = new AtomicInteger();
    private volatile boolean failing;

    public CountingDataSource(DataSource target) {
        super(target);
    }

    public int connections() { return connections.get(); }

    public int statements() { return statements.get(); }

    /** Connections plus statements: anything that reached the database. */
    public int touches() { return connections.get() + statements.get(); }

    public void failing(boolean failing) { this.failing = failing; }

    @Override
    public Connection getConnection() throws SQLException {
        connections.incrementAndGet();
        if (failing) throw new SQLTransientConnectionException("database unreachable (test)");
        return counted(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        connections.incrementAndGet();
        if (failing) throw new SQLTransientConnectionException("database unreachable (test)");
        return counted(super.getConnection(username, password));
    }

    private Connection counted(Connection target) {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if (name.equals("prepareStatement") || name.equals("createStatement") || name.equals("prepareCall")) {
                        statements.incrementAndGet();
                    }
                    try {
                        return method.invoke(target, args);
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }
}
