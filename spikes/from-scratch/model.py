"""Small text-conditioned diffusion transformer for 16x16 RGBA textures.

Flow matching (predict velocity), CLIP text cross-attention, adaLN timestep
conditioning, 2x2 patch tokens (64 tokens at 16x16).
"""
import math

import torch
import torch.nn as nn
import torch.nn.functional as F


def modulate(x, shift, scale):
    return x * (1 + scale.unsqueeze(1)) + shift.unsqueeze(1)


class TimestepEmbedding(nn.Module):
    def __init__(self, dim, freq=128):
        super().__init__()
        self.freq = freq
        self.mlp = nn.Sequential(nn.Linear(freq, dim), nn.SiLU(), nn.Linear(dim, dim))

    def forward(self, t):
        half = self.freq // 2
        freqs = torch.exp(-math.log(10000.0) * torch.arange(half, device=t.device, dtype=t.dtype) / half)
        args = t[:, None] * freqs[None] * 1000.0
        emb = torch.cat([torch.cos(args), torch.sin(args)], dim=-1)
        return self.mlp(emb)


class SelfAttention(nn.Module):
    def __init__(self, dim, heads):
        super().__init__()
        self.heads = heads
        self.head_dim = dim // heads
        self.qkv = nn.Linear(dim, dim * 3)
        self.proj = nn.Linear(dim, dim)

    def forward(self, x):
        batch, tokens, dim = x.shape
        qkv = self.qkv(x).reshape(batch, tokens, 3, self.heads, self.head_dim).permute(2, 0, 3, 1, 4)
        q, k, v = qkv[0], qkv[1], qkv[2]
        out = F.scaled_dot_product_attention(q, k, v)
        return self.proj(out.transpose(1, 2).reshape(batch, tokens, dim))


class CrossAttention(nn.Module):
    def __init__(self, dim, heads, ctx_dim=512):
        super().__init__()
        self.heads = heads
        self.head_dim = dim // heads
        self.q = nn.Linear(dim, dim)
        self.kv = nn.Linear(ctx_dim, dim * 2)
        self.proj = nn.Linear(dim, dim)

    def forward(self, x, ctx, mask):
        batch, tokens, dim = x.shape
        ctx_len = ctx.shape[1]
        q = self.q(x).reshape(batch, tokens, self.heads, self.head_dim).transpose(1, 2)
        kv = self.kv(ctx).reshape(batch, ctx_len, 2, self.heads, self.head_dim).permute(2, 0, 3, 1, 4)
        k, v = kv[0], kv[1]
        attn_mask = mask[:, None, None, :] if mask is not None else None
        out = F.scaled_dot_product_attention(q, k, v, attn_mask=attn_mask)
        return self.proj(out.transpose(1, 2).reshape(batch, tokens, dim))


class DiTBlock(nn.Module):
    def __init__(self, dim, heads, mlp_ratio=4):
        super().__init__()
        self.norm1 = nn.LayerNorm(dim, elementwise_affine=False)
        self.self_attn = SelfAttention(dim, heads)
        self.norm2 = nn.LayerNorm(dim, elementwise_affine=False)
        self.cross_attn = CrossAttention(dim, heads)
        self.norm3 = nn.LayerNorm(dim, elementwise_affine=False)
        self.mlp = nn.Sequential(nn.Linear(dim, dim * mlp_ratio), nn.GELU(approximate="tanh"),
                                nn.Linear(dim * mlp_ratio, dim))
        self.ada = nn.Sequential(nn.SiLU(), nn.Linear(dim, 9 * dim))

    def forward(self, x, c, ctx, mask):
        s1, sh1, g1, s2, sh2, g2, s3, sh3, g3 = self.ada(c).chunk(9, dim=-1)
        x = x + g1.unsqueeze(1) * self.self_attn(modulate(self.norm1(x), sh1, s1))
        x = x + g2.unsqueeze(1) * self.cross_attn(modulate(self.norm2(x), sh2, s2), ctx, mask)
        x = x + g3.unsqueeze(1) * self.mlp(modulate(self.norm3(x), sh3, s3))
        return x


class TextureDiT(nn.Module):
    def __init__(self, in_ch=4, dim=256, depth=8, heads=8, patch=2, ctx_dim=512, image=16):
        super().__init__()
        self.patch = patch
        self.grid = image // patch
        self.in_ch = in_ch
        self.patch_embed = nn.Conv2d(in_ch, dim, kernel_size=patch, stride=patch)
        self.pos = nn.Parameter(torch.zeros(1, self.grid * self.grid, dim))
        nn.init.normal_(self.pos, std=0.02)
        self.time = TimestepEmbedding(dim)
        self.blocks = nn.ModuleList([DiTBlock(dim, heads) for _ in range(depth)])
        self.final_norm = nn.LayerNorm(dim, elementwise_affine=False)
        self.final_ada = nn.Sequential(nn.SiLU(), nn.Linear(dim, 2 * dim))
        self.final = nn.Linear(dim, patch * patch * in_ch)

    def forward(self, x, t, ctx, mask):
        b = x.shape[0]
        h = self.patch_embed(x).flatten(2).transpose(1, 2) + self.pos
        c = self.time(t)
        for block in self.blocks:
            h = block(h, c, ctx, mask)
        shift, scale = self.final_ada(c).chunk(2, dim=-1)
        h = modulate(self.final_norm(h), shift, scale)
        h = self.final(h)
        p = self.patch
        g = self.grid
        h = h.reshape(b, g, g, p, p, self.in_ch).permute(0, 5, 1, 3, 2, 4)
        return h.reshape(b, self.in_ch, g * p, g * p)
