package vn.unicom.thi360.attempt.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.asm.ClassReader;
import org.springframework.asm.ClassVisitor;
import org.springframework.asm.MethodVisitor;
import org.springframework.asm.Opcodes;

/**
 * The per-part asset-set cache (spec R-6, AC-36) relies on an item's {@code in_scope} never
 * changing after the part is generated: only the constructor may assign it.
 */
class AttemptItemInScopeImmutableTest {

    @Test
    void onlyTheConstructorAssignsInScope() throws IOException {
        String owner = AttemptItem.class.getName().replace('.', '/');
        List<String> writers = new ArrayList<>();
        try (InputStream bytes = AttemptItem.class.getResourceAsStream(AttemptItem.class.getSimpleName() + ".class")) {
            new ClassReader(bytes)
                    .accept(
                            new ClassVisitor(Opcodes.ASM9) {
                                @Override
                                public MethodVisitor visitMethod(
                                        int access, String name, String descriptor, String signature, String[] exceptions) {
                                    return new MethodVisitor(Opcodes.ASM9) {
                                        @Override
                                        public void visitFieldInsn(int opcode, String fieldOwner, String field, String fieldDescriptor) {
                                            if (opcode == Opcodes.PUTFIELD && fieldOwner.equals(owner) && field.equals("inScope")) {
                                                writers.add(name);
                                            }
                                        }
                                    };
                                }
                            },
                            0);
        }

        assertThat(writers).isNotEmpty().allMatch("<init>"::equals);
    }
}
