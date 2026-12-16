package com.chatapp.server;

import com.chatapp.common.crypto.CryptoUtils;
import com.chatapp.common.model.GroupInfo;

import java.io.File;
import java.security.GeneralSecurityException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SQLite persistence for user accounts (PBKDF2-SHA256 salted hashes),
 * RSA public keys, and group chat memberships.
 * Server never stores private keys, session keys, or plaintext messages.
 */
public class DatabaseManager {

    private final Connection conn;

    public DatabaseManager(String dbPath) throws SQLException {
        File dbFile = new File(dbPath);
        File parent = dbFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        this.conn = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
        initSchema();
    }

    private void initSchema() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("""
                CREATE TABLE IF NOT EXISTS users (
                    username TEXT PRIMARY KEY,
                    password_hash TEXT NOT NULL,
                    public_key BLOB,
                    created_at INTEGER NOT NULL
                )
                """);
            st.execute("""
                CREATE TABLE IF NOT EXISTS groups (
                    group_id TEXT PRIMARY KEY,
                    group_name TEXT NOT NULL,
                    creator TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )
                """);
            st.execute("""
                CREATE TABLE IF NOT EXISTS group_members (
                    group_id TEXT NOT NULL,
                    username TEXT NOT NULL,
                    PRIMARY KEY (group_id, username)
                )
                """);
        }
    }

    public synchronized boolean registerUser(String username, String password)
            throws SQLException, GeneralSecurityException {
        if (userExists(username)) {
            return false;
        }
        String hash = CryptoUtils.hashPassword(password);
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO users(username, password_hash, created_at) VALUES (?, ?, ?)")) {
            ps.setString(1, username);
            ps.setString(2, hash);
            ps.setLong(3, System.currentTimeMillis());
            ps.executeUpdate();
            return true;
        }
    }

    public synchronized boolean authenticateUser(String username, String password)
            throws SQLException, GeneralSecurityException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT password_hash FROM users WHERE username = ?")) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return false;
                }
                return CryptoUtils.verifyPassword(password, rs.getString("password_hash"));
            }
        }
    }

    public synchronized boolean userExists(String username) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM users WHERE username = ?")) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public synchronized void updatePublicKey(String username, byte[] publicKey) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE users SET public_key = ? WHERE username = ?")) {
            ps.setBytes(1, publicKey);
            ps.setString(2, username);
            ps.executeUpdate();
        }
    }

    public synchronized byte[] getPublicKey(String username) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT public_key FROM users WHERE username = ?")) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getBytes("public_key");
                }
                return null;
            }
        }
    }

    public synchronized Map<String, byte[]> getAllUsersWithPublicKeys() throws SQLException {
        Map<String, byte[]> result = new LinkedHashMap<>();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT username, public_key FROM users ORDER BY username ASC")) {
            while (rs.next()) {
                result.put(rs.getString("username"), rs.getBytes("public_key"));
            }
        }
        return result;
    }

    public synchronized void createGroup(String groupId, String groupName, String creator, List<String> members)
            throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO groups(group_id, group_name, creator, created_at) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, groupId);
            ps.setString(2, groupName);
            ps.setString(3, creator);
            ps.setLong(4, System.currentTimeMillis());
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT OR IGNORE INTO group_members(group_id, username) VALUES (?, ?)")) {
            for (String m : members) {
                ps.setString(1, groupId);
                ps.setString(2, m);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    public synchronized List<String> getGroupMembers(String groupId) throws SQLException {
        List<String> members = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT username FROM group_members WHERE group_id = ? ORDER BY username ASC")) {
            ps.setString(1, groupId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    members.add(rs.getString("username"));
                }
            }
        }
        return members;
    }

    public synchronized List<GroupInfo> getGroupsForUser(String username) throws SQLException {
        List<GroupInfo> groups = new ArrayList<>();
        String sql = """
            SELECT g.group_id, g.group_name, g.creator
            FROM groups g
            JOIN group_members gm ON g.group_id = gm.group_id
            WHERE gm.username = ?
            ORDER BY g.created_at DESC
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, username);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String gid = rs.getString("group_id");
                    String gname = rs.getString("group_name");
                    String creator = rs.getString("creator");
                    groups.add(new GroupInfo(gid, gname, creator, getGroupMembers(gid)));
                }
            }
        }
        return groups;
    }

    public synchronized void close() {
        try {
            conn.close();
        } catch (SQLException ignored) {}
    }
}
