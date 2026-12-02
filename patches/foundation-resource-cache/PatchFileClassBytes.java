import java.nio.file.*;
import java.util.*;
import java.util.jar.JarFile;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

/** Builds the two integration classes against the pinned Foundation 0.22.2 / StellarCore 1.6.11 pair. */
public final class PatchFileClassBytes implements Opcodes {
    static final String LOADER="top/outlands/foundation/boot/ActualClassLoader";
    static final String HELPER="top/outlands/foundation/boot/FileClassBytes";
    static final String MOD="github/kasuminova/stellarcore/StellarCore";
    static final String FIELD="gc112$fileClassBytes";
    static final String FINISH="gc112$finishFileClassBytes";
    static final String FINISH_DESC="(Ljava/lang/ClassLoader;Ljava/util/concurrent/ConcurrentMap;)V";

    static void require(boolean ok,String what) {
        if(!ok) throw new IllegalArgumentException("Unexpected bytecode: "+what);
    }
    static MethodInsnNode call(int op,String owner,String name,String desc) {
        return new MethodInsnNode(op,owner,name,desc,op==INVOKEINTERFACE);
    }
    static MethodNode method(ClassNode c,String name,String desc) {
        return c.methods.stream().filter(m->m.name.equals(name)&&m.desc.equals(desc)).findFirst().orElseThrow();
    }
    static boolean field(AbstractInsnNode i,String name,int op) {
        return i instanceof FieldInsnNode f && f.owner.equals(LOADER) && f.name.equals(name) && f.getOpcode()==op;
    }
    static AbstractInsnNode next(AbstractInsnNode n) {
        do { n=n.getNext(); } while(n.getOpcode()<0);
        return n;
    }
    static AbstractInsnNode prev(AbstractInsnNode n) {
        do { n=n.getPrevious(); } while(n.getOpcode()<0);
        return n;
    }
    static void patchLookup(MethodNode m) {
        var ins=m.instructions;
        int hits=0;
        for(var i:ins.toArray()) {
            if(!(i instanceof MethodInsnNode hit) || !hit.owner.equals("java/util/Map") || !hit.name.equals("containsKey")) continue;
            var first=i.getPrevious().getPrevious();
            require(field(first,"resourceCache",GETFIELD),m.name+" cache receiver");
            require(i.getNext() instanceof JumpInsnNode j && j.getOpcode()==IFEQ,m.name+" branch");
            var branch=(JumpInsnNode)i.getNext();
            var end=branch.getNext();
            while(end!=branch.label && end.getOpcode()!=ARETURN) end=end.getNext();
            require(end.getOpcode()==ARETURN,m.name+" cached return");
            var code=new InsnList();
            code.add(new FieldInsnNode(GETFIELD,LOADER,FIELD,"L"+HELPER+";"));
            code.add(new VarInsnNode(ALOAD,1));
            code.add(call(INVOKEVIRTUAL,HELPER,"get","(Ljava/lang/String;)[B"));
            int local=m.maxLocals++;
            code.add(new VarInsnNode(ASTORE,local));
            code.add(new VarInsnNode(ALOAD,local));
            code.add(new JumpInsnNode(IFNULL,branch.label));
            code.add(new VarInsnNode(ALOAD,local));
            code.add(new InsnNode(ARETURN));
            ins.insertBefore(first,code);
            var after=end.getNext();
            while(first!=after) { var next=first.getNext(); ins.remove(first); first=next; }
            hits++;
        }
        require(hits==1,m.name+" hit count");
    }
    static void patchLoader(ClassNode c) {
        require(c.fields.stream().noneMatch(f->f.name.equals(FIELD)),"already patched");
        c.fields.add(new FieldNode(ACC_PRIVATE|ACC_FINAL,FIELD,"L"+HELPER+";",null,null));
        var ctor=method(c,"<init>","([Ljava/net/URL;Ljava/lang/ClassLoader;)V");
        var stores=Arrays.stream(ctor.instructions.toArray()).filter(i->field(i,"resourceCache",PUTFIELD)).toList();
        require(stores.size()==1,"original cache constructor");
        var init=new InsnList();
        init.add(new VarInsnNode(ALOAD,0));
        init.add(new TypeInsnNode(NEW,HELPER));
        init.add(new InsnNode(DUP));
        init.add(new VarInsnNode(ALOAD,0));
        init.add(new FieldInsnNode(GETFIELD,LOADER,"resourceCache","Ljava/util/Map;"));
        init.add(call(INVOKESPECIAL,HELPER,"<init>","(Ljava/util/Map;)V"));
        init.add(new FieldInsnNode(PUTFIELD,LOADER,FIELD,"L"+HELPER+";"));
        ctor.instructions.insert(stores.get(0),init);
        var get=method(c,"getClassBytes","(Ljava/lang/String;)[B");
        patchLookup(get);
        patchLookup(method(c,"testGetClassBytes","(Ljava/lang/String;)[B"));
        int reads=0;
        for(var i:get.instructions.toArray()) {
            if(!(i instanceof MethodInsnNode load) || !load.name.equals("readFully")) continue;
            var save=(VarInsnNode)next(i);
            var receiver=next(next(save));
            require(save.getOpcode()==ASTORE && field(receiver,"resourceCache",GETFIELD),"URL read receiver");
            var key=(VarInsnNode)next(receiver);
            var bytes=(VarInsnNode)next(key);
            var put=(MethodInsnNode)next(bytes);
            require(key.var==1 && bytes.var==save.var && put.name.equals("put") && put.getNext().getOpcode()==POP,"URL read insert");
            var stream=prev(i);
            require(stream instanceof VarInsnNode s && s.getOpcode()==ALOAD,"stream local");
            var open=Arrays.stream(get.instructions.toArray()).filter(n->n instanceof MethodInsnNode f && f.owner.equals("java/net/URL") && f.name.equals("openStream")).toList();
            require(open.size()==1 && prev(open.get(0)) instanceof VarInsnNode,"URL local");
            var url=(VarInsnNode)prev(open.get(0));
            get.instructions.set(receiver,new FieldInsnNode(GETFIELD,LOADER,FIELD,"L"+HELPER+";"));
            get.instructions.insertBefore(put,new VarInsnNode(ALOAD,url.var));
            get.instructions.remove(put.getNext());
            get.instructions.set(put,call(INVOKEVIRTUAL,HELPER,"remember","(Ljava/lang/String;[BLjava/net/URL;)V"));
            reads++;
        }
        require(reads==1,"successful disk read path");
        var finish=new MethodNode(ACC_PUBLIC|ACC_STATIC,FINISH,FINISH_DESC,null,null);
        var skip=new Label();
        finish.visitVarInsn(ALOAD,0);
        finish.visitTypeInsn(INSTANCEOF,LOADER);
        finish.visitJumpInsn(IFEQ,skip);
        finish.visitVarInsn(ALOAD,0);
        finish.visitTypeInsn(CHECKCAST,LOADER);
        finish.visitFieldInsn(GETFIELD,LOADER,FIELD,"L"+HELPER+";");
        finish.visitVarInsn(ALOAD,1);
        finish.visitMethodInsn(INVOKEVIRTUAL,HELPER,"finish","(Ljava/util/concurrent/ConcurrentMap;)V",false);
        finish.visitLabel(skip);
        finish.visitFrame(F_SAME,0,null,0,null);
        finish.visitInsn(RETURN);
        c.methods.add(finish);
    }
    static void patchLifecycle(ClassNode c) {
        var m=method(c,"loadComplete","(Lnet/minecraftforge/fml/common/event/FMLLoadCompleteEvent;)V");
        var returns=Arrays.stream(m.instructions.toArray()).filter(i->i.getOpcode()==RETURN).toList();
        require(returns.size()==1,"StellarCore load-complete exit");
        var hook=new InsnList();
        hook.add(new LdcInsnNode(Type.getObjectType(MOD)));
        hook.add(call(INVOKEVIRTUAL,"java/lang/Class","getClassLoader","()Ljava/lang/ClassLoader;"));
        hook.add(call(INVOKESTATIC,"github/kasuminova/stellarcore/FoundationFileCache","finish","(Ljava/lang/ClassLoader;)V"));
        m.instructions.insertBefore(returns.get(0),hook);
    }
    public static void main(String[] args)throws Exception {
        String[] classes={LOADER,MOD};
        for(int j=0;j<2;j++) try(var jar=new JarFile(args[j])) {
            var entry=classes[j]+".class";
            var reader=new ClassReader(jar.getInputStream(jar.getJarEntry(entry)));
            var c=new ClassNode(); reader.accept(c,0);
            if(j==0) patchLoader(c); else patchLifecycle(c);
            var out=new ClassWriter(reader,ClassWriter.COMPUTE_MAXS);
            c.accept(out);
            Path target=Path.of(args[2]).resolve(entry);
            Files.createDirectories(target.getParent()); Files.write(target,out.toByteArray());
        }
    }
}
