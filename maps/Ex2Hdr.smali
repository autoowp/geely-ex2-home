.class public final Lex2fix/Ex2Hdr;
.super Ljava/lang/Object;
.source "Ex2Hdr.java"


# direct methods
.method public constructor <init>()V
    .registers 1

    .line 8
    invoke-direct {p0}, Ljava/lang/Object;-><init>()V

    return-void
.end method

.method public static a(Lorg/chromium/net/BidirectionalStream$Builder;Ljava/lang/String;Ljava/lang/String;)V
    .registers 3

    .line 10
    invoke-static {p1, p2}, Lex2fix/Ex2Hdr;->fix(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;

    move-result-object p2

    invoke-virtual {p0, p1, p2}, Lorg/chromium/net/BidirectionalStream$Builder;->addHeader(Ljava/lang/String;Ljava/lang/String;)Lorg/chromium/net/BidirectionalStream$Builder;

    return-void
.end method

.method public static fix(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;
    .registers 11

    :try_start_0
    const-string v0, "x-gmm-client-bin"

    .line 15
    invoke-virtual {v0, p0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result p0

    if-eqz p0, :cond_92

    if-nez p1, :cond_c

    goto/16 :goto_92

    :cond_c
    const/16 p0, 0x2d

    .line 16
    invoke-virtual {p1, p0}, Ljava/lang/String;->indexOf(I)I

    move-result p0

    const/4 v0, 0x1

    const/4 v1, 0x0

    if-gez p0, :cond_21

    const/16 p0, 0x5f

    invoke-virtual {p1, p0}, Ljava/lang/String;->indexOf(I)I

    move-result p0

    if-ltz p0, :cond_1f

    goto :goto_21

    :cond_1f
    move p0, v1

    goto :goto_22

    :cond_21
    :goto_21
    move p0, v0

    :goto_22
    const-string v2, "="

    .line 17
    invoke-virtual {p1, v2}, Ljava/lang/String;->endsWith(Ljava/lang/String;)Z

    move-result v2

    if-eqz p0, :cond_2f

    .line 18
    invoke-static {}, Ljava/util/Base64;->getUrlDecoder()Ljava/util/Base64$Decoder;

    move-result-object v3

    goto :goto_33

    :cond_2f
    invoke-static {}, Ljava/util/Base64;->getDecoder()Ljava/util/Base64$Decoder;

    move-result-object v3

    :goto_33
    invoke-virtual {v3, p1}, Ljava/util/Base64$Decoder;->decode(Ljava/lang/String;)[B

    move-result-object v3

    .line 19
    array-length v4, v3

    const/4 v5, 0x2

    if-lt v4, v5, :cond_92

    aget-byte v4, v3, v1

    const/16 v6, 0xa

    if-ne v4, v6, :cond_92

    aget-byte v4, v3, v0

    if-eqz v4, :cond_46

    goto :goto_92

    .line 21
    :cond_46
    invoke-static {}, Ljava/util/Locale;->getDefault()Ljava/util/Locale;

    move-result-object v4

    invoke-virtual {v4}, Ljava/util/Locale;->getCountry()Ljava/lang/String;

    move-result-object v4

    if-eqz v4, :cond_5d

    .line 22
    invoke-virtual {v4}, Ljava/lang/String;->length()I

    move-result v7

    if-ne v7, v5, :cond_5d

    sget-object v7, Ljava/util/Locale;->ROOT:Ljava/util/Locale;

    invoke-virtual {v4, v7}, Ljava/lang/String;->toUpperCase(Ljava/util/Locale;)Ljava/lang/String;

    move-result-object v4

    goto :goto_5f

    :cond_5d
    const-string v4, "TH"

    :goto_5f
    const-string v7, "US-ASCII"

    invoke-virtual {v4, v7}, Ljava/lang/String;->getBytes(Ljava/lang/String;)[B

    move-result-object v4

    .line 23
    array-length v7, v3

    array-length v8, v4

    add-int/2addr v7, v8

    new-array v7, v7, [B

    .line 24
    aput-byte v6, v7, v1

    array-length v6, v4

    int-to-byte v6, v6

    aput-byte v6, v7, v0

    .line 25
    array-length v0, v4

    invoke-static {v4, v1, v7, v5, v0}, Ljava/lang/System;->arraycopy(Ljava/lang/Object;ILjava/lang/Object;II)V

    .line 26
    array-length v0, v4

    add-int/2addr v0, v5

    array-length v1, v3

    sub-int/2addr v1, v5

    invoke-static {v3, v5, v7, v0, v1}, Ljava/lang/System;->arraycopy(Ljava/lang/Object;ILjava/lang/Object;II)V

    if-eqz p0, :cond_82

    .line 27
    invoke-static {}, Ljava/util/Base64;->getUrlEncoder()Ljava/util/Base64$Encoder;

    move-result-object p0

    goto :goto_86

    :cond_82
    invoke-static {}, Ljava/util/Base64;->getEncoder()Ljava/util/Base64$Encoder;

    move-result-object p0

    :goto_86
    if-eqz v2, :cond_89

    goto :goto_8d

    .line 28
    :cond_89
    invoke-virtual {p0}, Ljava/util/Base64$Encoder;->withoutPadding()Ljava/util/Base64$Encoder;

    move-result-object p0

    :goto_8d
    invoke-virtual {p0, v7}, Ljava/util/Base64$Encoder;->encodeToString([B)Ljava/lang/String;

    move-result-object p0
    :try_end_91
    .catchall {:try_start_0 .. :try_end_91} :catchall_92

    return-object p0

    :catchall_92
    :cond_92
    :goto_92
    return-object p1
.end method
