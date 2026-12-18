"""Pixel-space conv UNet for 16x16 RGBA texture diffusion.

Same interface as TextureDiT: forward(x, t, ctx, mask) -> velocity.
CLIP cross-attention at every level, self-attention at 8x8 and 4x4.
"""
import torch
import torch.nn as nn
import torch.nn.functional as F

from model import TimestepEmbedding


class SelfAttention2d(nn.Module):
    def __init__(self, ch, heads):
        super().__init__()
        self.heads = heads
        self.head_dim = ch // heads
        self.norm = nn.GroupNorm(32, ch)
        self.qkv = nn.Linear(ch, ch * 3)
        self.proj = nn.Linear(ch, ch)

    def forward(self, x):
        b, c, h, w = x.shape
        t = self.norm(x).flatten(2).transpose(1, 2)
        qkv = self.qkv(t).reshape(b, h * w, 3, self.heads, self.head_dim).permute(2, 0, 3, 1, 4)
        q, k, v = qkv[0], qkv[1], qkv[2]
        out = F.scaled_dot_product_attention(q, k, v)
        out = out.transpose(1, 2).reshape(b, h * w, c)
        return x + self.proj(out).transpose(1, 2).reshape(b, c, h, w)


class CrossAttention2d(nn.Module):
    def __init__(self, ch, heads, ctx_dim=512):
        super().__init__()
        self.heads = heads
        self.head_dim = ch // heads
        self.norm = nn.GroupNorm(32, ch)
        self.q = nn.Linear(ch, ch)
        self.kv = nn.Linear(ctx_dim, ch * 2)
        self.proj = nn.Linear(ch, ch)

    def forward(self, x, ctx, mask):
        b, c, h, w = x.shape
        t = self.norm(x).flatten(2).transpose(1, 2)
        q = self.q(t).reshape(b, h * w, self.heads, self.head_dim).transpose(1, 2)
        kv = self.kv(ctx).reshape(b, -1, 2, self.heads, self.head_dim).permute(2, 0, 3, 1, 4)
        k, v = kv[0], kv[1]
        out = F.scaled_dot_product_attention(q, k, v, attn_mask=mask[:, None, None, :])
        out = out.transpose(1, 2).reshape(b, h * w, c)
        return x + self.proj(out).transpose(1, 2).reshape(b, c, h, w)


class ResBlock(nn.Module):
    def __init__(self, in_ch, out_ch, t_dim, heads=8, cross=True, self_attn=False):
        super().__init__()
        self.norm1 = nn.GroupNorm(32, in_ch)
        self.conv1 = nn.Conv2d(in_ch, out_ch, 3, padding=1)
        self.temb = nn.Linear(t_dim, out_ch)
        self.norm2 = nn.GroupNorm(32, out_ch)
        self.conv2 = nn.Conv2d(out_ch, out_ch, 3, padding=1)
        self.skip = nn.Conv2d(in_ch, out_ch, 1) if in_ch != out_ch else nn.Identity()
        self.self_attn = SelfAttention2d(out_ch, heads) if self_attn else None
        self.cross = CrossAttention2d(out_ch, heads) if cross else None

    def forward(self, x, temb, ctx, mask):
        h = self.conv1(F.silu(self.norm1(x)))
        h = h + self.temb(F.silu(temb))[:, :, None, None]
        h = self.conv2(F.silu(self.norm2(h))) + self.skip(x)
        if self.self_attn is not None:
            h = self.self_attn(h)
        if self.cross is not None:
            h = self.cross(h, ctx, mask)
        return h


class TextureUNet(nn.Module):
    def __init__(self, in_ch=4, base=64, t_dim=256, ctx_dim=512):
        super().__init__()
        c1, c2, c3 = base, base * 2, base * 4
        self.time = TimestepEmbedding(t_dim)
        self.stem = nn.Conv2d(in_ch, c1, 3, padding=1)

        self.d0a = ResBlock(c1, c1, t_dim)
        self.d0b = ResBlock(c1, c1, t_dim)
        self.down0 = nn.Conv2d(c1, c1, 3, stride=2, padding=1)

        self.d1a = ResBlock(c1, c2, t_dim)
        self.d1b = ResBlock(c2, c2, t_dim, self_attn=True)
        self.down1 = nn.Conv2d(c2, c2, 3, stride=2, padding=1)

        self.d2a = ResBlock(c2, c3, t_dim)
        self.d2b = ResBlock(c3, c3, t_dim, self_attn=True)

        self.mid1 = ResBlock(c3, c3, t_dim, self_attn=True)
        self.mid2 = ResBlock(c3, c3, t_dim)

        self.up1 = nn.Upsample(scale_factor=2, mode="nearest")
        self.u1a = ResBlock(c3 + c2, c2, t_dim)
        self.u1b = ResBlock(c2, c2, t_dim, self_attn=True)
        self.up0 = nn.Upsample(scale_factor=2, mode="nearest")
        self.u0a = ResBlock(c2 + c1, c1, t_dim)
        self.u0b = ResBlock(c1, c1, t_dim)

        self.out_norm = nn.GroupNorm(32, c1)
        self.out = nn.Conv2d(c1, in_ch, 3, padding=1)

    def forward(self, x, t, ctx, mask):
        temb = self.time(t)
        h = self.stem(x)
        s0 = self.d0b(self.d0a(h, temb, ctx, mask), temb, ctx, mask)
        h = self.down0(s0)
        s1 = self.d1b(self.d1a(h, temb, ctx, mask), temb, ctx, mask)
        h = self.down1(s1)
        h = self.d2b(self.d2a(h, temb, ctx, mask), temb, ctx, mask)
        h = self.mid2(self.mid1(h, temb, ctx, mask), temb, ctx, mask)
        h = self.u1b(self.u1a(torch.cat([self.up1(h), s1], 1), temb, ctx, mask), temb, ctx, mask)
        h = self.u0b(self.u0a(torch.cat([self.up0(h), s0], 1), temb, ctx, mask), temb, ctx, mask)
        return self.out(F.silu(self.out_norm(h)))
