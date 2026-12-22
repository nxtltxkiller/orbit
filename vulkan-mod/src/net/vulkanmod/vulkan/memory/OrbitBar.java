package net.vulkanmod.vulkan.memory;

import net.vulkanmod.vulkan.memory.buffer.Buffer;
import org.lwjgl.vulkan.VkMemoryHeap;
import org.lwjgl.vulkan.VkMemoryType;

/** The card's own memory, written by the processor (orbit.vk.Bar). Lives here because VulkanMod's class for it is not public. */
public class OrbitBar extends MemoryTypes.MappableMemory {
    public OrbitBar(VkMemoryType t, VkMemoryHeap h) { super(MemoryType.Type.DEVICE_LOCAL, t, h); }
    @Override public void createBuffer(Buffer b, long size) { MemoryManager.getInstance().createBuffer(b, size, 3 | b.usage, 7); }
}
