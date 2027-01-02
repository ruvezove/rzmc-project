package org.rzmc.playit.internal;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.GroupPrincipal;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Owner-only, create-new local credential persistence. Fails closed when privacy cannot be verified. */
final class PrivateAgentKeyStore {
    private static final Set<PosixFilePermission> DIRECTORY_PERMISSIONS = Set.of(
        PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE);
    private static final Set<PosixFilePermission> FILE_PERMISSIONS = Set.of(
        PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
    private static final int MAX_KEY_BYTES = 4096;
    private final Path directory;
    private final Path keyFile;
    private final boolean posix;
    private final UserPrincipal owner;

    private PrivateAgentKeyStore(Path directory, boolean posix, UserPrincipal owner) {
        this.directory = directory;
        this.keyFile = directory.resolve("agent_key.txt");
        this.posix = posix;
        this.owner = owner;
    }

    private static PrivateAgentKeyStore inspectContainer(Path container) throws IOException {
        if (!Files.isDirectory(container, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid key container");
        var fileStore = Files.getFileStore(container);
        boolean posix = fileStore.supportsFileAttributeView("posix");
        if (!posix && !fileStore.supportsFileAttributeView("acl")) throw new IOException("No private file permissions");
        UserPrincipal owner = Files.getOwner(container, LinkOption.NOFOLLOW_LINKS);
        if (owner instanceof GroupPrincipal) throw new IOException("Invalid credential owner");
        return new PrivateAgentKeyStore(container.resolve("playit"), posix, owner);
    }

    static PrivateAgentKeyStore prepareNew(Path container) throws IOException {
        PrivateAgentKeyStore store = inspectContainer(container);
        if (!Files.exists(store.directory, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectory(store.directory, store.privateAttribute(true));
        }
        store.requirePrivate(store.directory, true);
        if (Files.exists(store.keyFile, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Credential already provisioned");
        return store;
    }

    /** Metadata only: no credential bytes read, disclosed, or transmitted. */
    static boolean hasPrivateKey(Path container) throws IOException {
        PrivateAgentKeyStore store = inspectContainer(container);
        if (!Files.exists(store.keyFile, LinkOption.NOFOLLOW_LINKS)) return false;
        store.requirePrivate(store.directory, true);
        store.requirePrivate(store.keyFile, false);
        long size = Files.size(store.keyFile);
        if (size <= 0 || size > MAX_KEY_BYTES) throw new IOException("Invalid credential size");
        return true;
    }

    /** Delete only the verified local credential; never read key bytes or touch remote resources. */
    static boolean removeExisting(Path container) throws IOException {
        PrivateAgentKeyStore store = inspectContainer(container);
        if (Files.notExists(store.directory, LinkOption.NOFOLLOW_LINKS)) return false;
        store.requirePrivate(store.directory, true);
        if (Files.notExists(store.keyFile, LinkOption.NOFOLLOW_LINKS)) return false;
        store.requirePrivate(store.keyFile, false);
        return Files.deleteIfExists(store.keyFile);
    }

    /** Same privacy requirements for an operator-provisioned key as for a newly accepted key. */
    static String readExisting(Path container) throws IOException {
        PrivateAgentKeyStore store = inspectContainer(container);
        store.requirePrivate(store.directory, true);
        store.requirePrivate(store.keyFile, false);
        try (var source = Files.newInputStream(store.keyFile, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = source.readNBytes(MAX_KEY_BYTES + 1);
            try {
                if (bytes.length == 0 || bytes.length > MAX_KEY_BYTES) throw new IOException("Invalid key file size");
                String key = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().strip();
                if (key.isEmpty() || key.chars().anyMatch(Character::isWhitespace)) throw new IOException("Invalid key file format");
                return key;
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }
    }

    private FileAttribute<?> privateAttribute(boolean directory) {
        if (this.posix) return PosixFilePermissions.asFileAttribute(directory ? DIRECTORY_PERMISSIONS : FILE_PERMISSIONS);
        List<AclEntry> acl = List.of(AclEntry.newBuilder().setType(AclEntryType.ALLOW)
            .setPrincipal(this.owner).setPermissions(EnumSet.allOf(AclEntryPermission.class)).build());
        return new FileAttribute<List<AclEntry>>() {
            @Override public String name() { return "acl:acl"; }
            @Override public List<AclEntry> value() { return acl; }
        };
    }

    private void requirePrivate(Path path, boolean directory) throws IOException {
        boolean expectedType = directory ? Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)
                                         : Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
        if (!expectedType || !Files.getOwner(path, LinkOption.NOFOLLOW_LINKS).equals(this.owner)) {
            throw new IOException("Credential directory or file owner mismatch");
        }
        if (this.posix) {
            if (!Files.getPosixFilePermissions(path, LinkOption.NOFOLLOW_LINKS)
                    .equals(directory ? DIRECTORY_PERMISSIONS : FILE_PERMISSIONS)) {
                throw new IOException("Credential permissions not private");
            }
        } else {
            AclFileAttributeView view = Files.getFileAttributeView(path, AclFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
            if (view == null) throw new IOException("Credential ACL unavailable");
            boolean ownerAllowed = false;
            for (AclEntry entry : view.getAcl()) {
                if (entry.type() == AclEntryType.ALLOW && !entry.permissions().isEmpty()) {
                    if (!entry.principal().equals(this.owner)) throw new IOException("Credential ACL permits another principal");
                    ownerAllowed = true;
                }
            }
            if (!ownerAllowed) throw new IOException("Credential owner ACL unavailable");
        }
    }

    void writeNew(String key) throws IOException {
        if (key == null || key.isBlank() || key.chars().anyMatch(Character::isWhitespace)) {
            throw new IOException("Invalid credential format");
        }
        byte[] bytes = key.getBytes(StandardCharsets.UTF_8);
        try {
            if (bytes.length > MAX_KEY_BYTES) throw new IOException("Invalid credential size");
            requirePrivate(this.directory, true);
            // No overwrite, no following symlinks. Verify access before writing any sensitive bytes.
            Set<OpenOption> options = Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            try (FileChannel file = FileChannel.open(this.keyFile, options, privateAttribute(false))) {
                requirePrivate(this.keyFile, false);
                ByteBuffer data = ByteBuffer.wrap(bytes);
                while (data.hasRemaining()) file.write(data);
                file.force(true);
            }
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }
}
