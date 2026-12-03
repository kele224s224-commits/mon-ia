package com.soumah.starfighter

import android.content.Context
import android.content.SharedPreferences
import android.graphics.*
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.concurrent.Executors
import kotlin.math.*
import kotlin.random.Random

class MainActivity : AppCompatActivity() {

    private lateinit var gameView: SpaceGameView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gameView = SpaceGameView(this)
        setContentView(gameView)

        ViewCompat.setOnApplyWindowInsetsListener(gameView) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            gameView.setSafeInsets(bars.top.toFloat(), bars.bottom.toFloat())
            v.setPadding(0, 0, 0, 0)
            insets
        }
    }

    override fun onPause() {
        super.onPause()
        gameView.pauseIfPlaying()
    }

    override fun onDestroy() {
        super.onDestroy()
        gameView.releaseAudio()
    }
}

private class SpaceGameView(context: Context) : View(context) {

    companion object {
        private const val STATE_MENU = 0
        private const val STATE_PLAYING = 1
        private const val STATE_PAUSED = 2
        private const val STATE_GAMEOVER = 3

        private const val ENEMY_SCOUT = 0
        private const val ENEMY_ZIGZAG = 1
        private const val ENEMY_TANK = 2
        private const val ENEMY_BOSS = 3

        private const val PWR_SPREAD = 0
        private const val PWR_SHIELD = 1
        private const val PWR_RAPID = 2
    }

    private data class Star(var x: Float, var y: Float, var speed: Float, var size: Float, var alpha: Int)
    private data class Bullet(var x: Float, var y: Float, var vx: Float, var vy: Float, var fromPlayer: Boolean, var color: Int)
    private data class Enemy(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        var radius: Float, var hp: Int, var maxHp: Int, var type: Int, var age: Float = 0f, var fireCd: Float = 1.2f
    )
    private data class Particle(var x: Float, var y: Float, var vx: Float, var vy: Float, var life: Float, var maxLife: Float, var size: Float, var color: Int)
    private data class PowerUp(var x: Float, var y: Float, var vy: Float, var type: Int)
    private data class FloatingText(var x: Float, var y: Float, var text: String, var life: Float, var color: Int)

    private val prefs: SharedPreferences = context.getSharedPreferences("kele_starfighter_prefs", Context.MODE_PRIVATE)
    private var bestScore = prefs.getInt("best_score", 0)

    private var state = STATE_MENU
    private var soundEnabled = true
    private var isNewRecord = false

    private var viewW = 1080f
    private var viewH = 1920f
    private var safeTop = 48f
    private var safeBottom = 32f

    // Joueur
    private var playerX = 540f
    private var playerY = 1500f
    private val playerRadius = 36f
    private var lives = 3
    private var score = 0
    private var level = 1
    private var nextBossScore = 400
    private var shieldTimer = 0f
    private var spreadTimer = 0f
    private var rapidTimer = 0f
    private var invulnTimer = 0f
    private var fireCooldown = 0f
    private var spawnTimer = 0.8f
    private var shakeTimer = 0f

    // Contrôle tactile relatif
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var dragging = false

    // Boutons HUD (coordonnées calculées)
    private val pauseRect = RectF()
    private val soundRect = RectF()

    // Entités
    private val stars = mutableListOf<Star>()
    private val bullets = mutableListOf<Bullet>()
    private val enemies = mutableListOf<Enemy>()
    private val particles = mutableListOf<Particle>()
    private val powerUps = mutableListOf<PowerUp>()
    private val floatingTexts = mutableListOf<FloatingText>()

    // Temps
    private var lastFrameNs = 0L

    // Pinceaux
    private val bgPaint = Paint()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
    }
    private val shipPath = Path()

    // Audio synthétique
    private val soundExecutor = Executors.newSingleThreadExecutor()
    private var audioTrack: AudioTrack? = null
    private var lastLaserSfxMs = 0L

    init {
        initAudio()
    }

    fun setSafeInsets(top: Float, bottom: Float) {
        safeTop = max(top, 28f)
        safeBottom = max(bottom, 20f)
    }

    fun pauseIfPlaying() {
        if (state == STATE_PLAYING) {
            state = STATE_PAUSED
            invalidate()
        }
    }

    private fun initAudio() {
        try {
            val sr = 22050
            val minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minBuf <= 0) return
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val fmt = AudioFormat.Builder()
                .setSampleRate(sr)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            audioTrack = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(max(minBuf, 4096))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            audioTrack?.play()
        } catch (_: Throwable) {
            audioTrack = null
        }
    }

    fun releaseAudio() {
        try {
            soundExecutor.shutdownNow()
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Throwable) {}
    }

    private fun playTone(fStart: Float, fEnd: Float, ms: Int, volume: Float, noiseMix: Float = 0f) {
        if (!soundEnabled || audioTrack == null) return
        soundExecutor.execute {
            try {
                val track = audioTrack ?: return@execute
                val sr = 22050
                val count = (sr * ms) / 1000
                val buf = ShortArray(count)
                var phase = 0.0
                for (i in 0 until count) {
                    val t = i.toFloat() / count
                    val freq = fStart + (fEnd - fStart) * t
                    phase += 2.0 * PI * freq / sr
                    val env = 1f - t
                    val wave = sin(phase).toFloat()
                    val noise = (Random.nextFloat() * 2f - 1f)
                    val sample = ((wave * (1f - noiseMix) + noise * noiseMix) * env * volume * 32767f).toInt()
                    buf[i] = sample.coerceIn(-32767, 32767).toShort()
                }
                track.write(buf, 0, buf.size)
            } catch (_: Throwable) {}
        }
    }

    private fun sfxLaser() {
        val now = System.currentTimeMillis()
        if (now - lastLaserSfxMs < 95) return
        lastLaserSfxMs = now
        playTone(920f, 280f, 45, 0.14f)
    }

    private fun sfxExplosion(big: Boolean = false) {
        playTone(if (big) 140f else 220f, 45f, if (big) 220 else 110, if (big) 0.35f else 0.22f, 0.65f)
    }

    private fun sfxPowerUp() {
        playTone(440f, 1180f, 140, 0.25f)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewW = max(w.toFloat(), 320f)
        viewH = max(h.toFloat(), 480f)
        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, viewH,
            Color.parseColor("#040714"), Color.parseColor("#0F172A"), Shader.TileMode.CLAMP
        )
        if (stars.isEmpty()) {
            for (i in 0 until 75) {
                val layer = Random.nextInt(1, 4)
                stars.add(
                    Star(
                        x = Random.nextFloat() * viewW,
                        y = Random.nextFloat() * viewH,
                        speed = layer * 65f + 40f,
                        size = layer * 1.4f + 1f,
                        alpha = 80 + layer * 55
                    )
                )
            }
        }
        if (state == STATE_MENU) {
            playerX = viewW / 2f
            playerY = viewH * 0.78f
        }
        val btnSize = 84f
        val topY = safeTop + 14f
        pauseRect.set(viewW - btnSize - 20f, topY, viewW - 20f, topY + btnSize)
        soundRect.set(viewW - btnSize * 2f - 34f, topY, viewW - btnSize - 34f, topY + btnSize)
    }

    private fun startNewGame() {
        score = 0
        lives = 3
        level = 1
        nextBossScore = 400
        shieldTimer = 2.5f
        spreadTimer = 0f
        rapidTimer = 0f
        invulnTimer = 0f
        fireCooldown = 0f
        spawnTimer = 0.6f
        shakeTimer = 0f
        isNewRecord = false
        bullets.clear()
        enemies.clear()
        particles.clear()
        powerUps.clear()
        floatingTexts.clear()
        playerX = viewW / 2f
        playerY = viewH * 0.78f
        state = STATE_PLAYING
        lastFrameNs = System.nanoTime()
        sfxPowerUp()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (state == STATE_MENU || state == STATE_GAMEOVER) {
                    startNewGame()
                    return true
                }
                if (state == STATE_PAUSED) {
                    state = STATE_PLAYING
                    lastFrameNs = System.nanoTime()
                    return true
                }
                if (soundRect.contains(x, y)) {
                    soundEnabled = !soundEnabled
                    return true
                }
                if (pauseRect.contains(x, y)) {
                    state = STATE_PAUSED
                    return true
                }
                lastTouchX = x
                lastTouchY = y
                dragging = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (state == STATE_PLAYING && dragging) {
                    val dx = x - lastTouchX
                    val dy = y - lastTouchY
                    playerX = (playerX + dx).coerceIn(playerRadius + 12f, viewW - playerRadius - 12f)
                    playerY = (playerY + dy).coerceIn(safeTop + 120f, viewH - safeBottom - playerRadius - 20f)
                    lastTouchX = x
                    lastTouchY = y
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0.016f else ((now - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = now

        if (state == STATE_PLAYING) {
            updateGame(dt)
        } else {
            updateStars(dt * 0.5f)
        }

        canvas.save()
        if (shakeTimer > 0f && state == STATE_PLAYING) {
            val mag = 12f * (shakeTimer / 0.3f)
            canvas.translate((Random.nextFloat() * 2f - 1f) * mag, (Random.nextFloat() * 2f - 1f) * mag)
        }

        // Fond étoilé
        canvas.drawRect(0f, 0f, viewW, viewH, bgPaint)
        for (s in stars) {
            paint.color = Color.WHITE
            paint.alpha = s.alpha
            canvas.drawCircle(s.x, s.y, s.size, paint)
        }
        paint.alpha = 255

        if (state != STATE_MENU) {
            drawEntities(canvas)
            drawPlayer(canvas)
            drawHud(canvas)
        }

        canvas.restore()

        if (state == STATE_MENU) drawMenuOverlay(canvas)
        else if (state == STATE_PAUSED) drawPauseOverlay(canvas)
        else if (state == STATE_GAMEOVER) drawGameOverOverlay(canvas)

        postInvalidateOnAnimation()
    }

    private fun updateStars(dt: Float) {
        for (s in stars) {
            s.y += s.speed * dt
            if (s.y > viewH + 10f) {
                s.y = -10f
                s.x = Random.nextFloat() * viewW
            }
        }
    }

    private fun updateGame(dt: Float) {
        updateStars(dt)
        if (shieldTimer > 0f) shieldTimer -= dt
        if (spreadTimer > 0f) spreadTimer -= dt
        if (rapidTimer > 0f) rapidTimer -= dt
        if (invulnTimer > 0f) invulnTimer -= dt
        if (shakeTimer > 0f) shakeTimer -= dt

        // Tir automatique du joueur
        fireCooldown -= dt
        if (fireCooldown <= 0f) {
            fireCooldown = if (rapidTimer > 0f) 0.09f else 0.17f
            val bulletColor = if (spreadTimer > 0f) Color.parseColor("#38BDF8") else Color.parseColor("#22D3EE")
            bullets.add(Bullet(playerX, playerY - playerRadius, 0f, -1250f, true, bulletColor))
            if (spreadTimer > 0f) {
                bullets.add(Bullet(playerX - 18f, playerY - 12f, -210f, -1200f, true, bulletColor))
                bullets.add(Bullet(playerX + 18f, playerY - 12f, 210f, -1200f, true, bulletColor))
            }
            sfxLaser()
        }

        // Apparition des ennemis et Boss
        val hasBoss = enemies.any { it.type == ENEMY_BOSS }
        if (!hasBoss) {
            if (score >= nextBossScore) {
                spawnBoss()
                nextBossScore += 550 + level * 150
            } else {
                spawnTimer -= dt
                if (spawnTimer <= 0f) {
                    spawnEnemy()
                    val baseInterval = (1.05f - level * 0.06f).coerceAtLeast(0.32f)
                    spawnTimer = baseInterval + Random.nextFloat() * 0.35f
                }
            }
        }

        // Mise à jour projectiles
        val bIt = bullets.iterator()
        while (bIt.hasNext()) {
            val b = bIt.next()
            b.x += b.vx * dt
            b.y += b.vy * dt
            if (b.y < -40f || b.y > viewH + 40f || b.x < -40f || b.x > viewW + 40f) {
                bIt.remove()
                continue
            }
            if (!b.fromPlayer && dist(b.x, b.y, playerX, playerY) < playerRadius * 0.85f) {
                bIt.remove()
                damagePlayer()
            }
        }

        // Mise à jour ennemis + collisions
        val eIt = enemies.iterator()
        while (eIt.hasNext()) {
            val e = eIt.next()
            e.age += dt
            when (e.type) {
                ENEMY_ZIGZAG -> {
                    e.y += e.vy * dt
                    e.x += sin(e.age * 4.5f) * 240f * dt
                    e.x = e.x.coerceIn(e.radius + 10f, viewW - e.radius - 10f)
                }
                ENEMY_BOSS -> {
                    if (e.y < safeTop + 210f) {
                        e.y += 140f * dt
                    } else {
                        e.x += e.vx * dt
                        if (e.x < e.radius + 20f || e.x > viewW - e.radius - 20f) {
                            e.vx = -e.vx
                            e.x = e.x.coerceIn(e.radius + 20f, viewW - e.radius - 20f)
                        }
                        e.fireCd -= dt
                        if (e.fireCd <= 0f) {
                            e.fireCd = (1.25f - level * 0.07f).coerceAtLeast(0.55f)
                            val angles = listOf(-0.35f, 0f, 0.35f)
                            for (a in angles) {
                                bullets.add(Bullet(e.x, e.y + e.radius * 0.7f, sin(a) * 520f, cos(a) * 520f, false, Color.parseColor("#FB7185")))
                            }
                        }
                    }
                }
                else -> {
                    e.x += e.vx * dt
                    e.y += e.vy * dt
                    if (e.type == ENEMY_TANK) {
                        e.fireCd -= dt
                        if (e.fireCd <= 0f && e.y > safeTop + 80f && e.y < viewH * 0.55f) {
                            e.fireCd = 2.0f
                            bullets.add(Bullet(e.x, e.y + e.radius, 0f, 460f, false, Color.parseColor("#F59E0B")))
                        }
                    }
                }
            }

            if (e.y > viewH + e.radius + 30f) {
                eIt.remove()
                continue
            }

            // Collision joueur <-> ennemi
            if (dist(e.x, e.y, playerX, playerY) < e.radius + playerRadius * 0.8f) {
                damagePlayer()
                if (e.type != ENEMY_BOSS) {
                    spawnExplosion(e.x, e.y, Color.parseColor("#F97316"), 14)
                    eIt.remove()
                    continue
                }
            }

            // Collision tirs joueur <-> ennemi
            val shotIt = bullets.iterator()
            var destroyed = false
            while (shotIt.hasNext()) {
                val b = shotIt.next()
                if (!b.fromPlayer) continue
                if (dist(b.x, b.y, e.x, e.y) < e.radius + 14f) {
                    shotIt.remove()
                    e.hp--
                    spawnExplosion(b.x, b.y, b.color, 4)
                    if (e.hp <= 0) {
                        onEnemyDestroyed(e)
                        eIt.remove()
                        destroyed = true
                        break
                    }
                }
            }
            if (destroyed) continue
        }

        // Bonus
        val pIt = powerUps.iterator()
        while (pIt.hasNext()) {
            val p = pIt.next()
            p.y += p.vy * dt
            if (p.y > viewH + 40f) {
                pIt.remove()
                continue
            }
            if (dist(p.x, p.y, playerX, playerY) < playerRadius + 30f) {
                applyPowerUp(p)
                pIt.remove()
            }
        }

        // Particules
        val partIt = particles.iterator()
        while (partIt.hasNext()) {
            val pt = partIt.next()
            pt.x += pt.vx * dt
            pt.y += pt.vy * dt
            pt.life -= dt
            if (pt.life <= 0f) partIt.remove()
        }

        // Textes flottants
        val ftIt = floatingTexts.iterator()
        while (ftIt.hasNext()) {
            val ft = ftIt.next()
            ft.y -= 70f * dt
            ft.life -= dt
            if (ft.life <= 0f) ftIt.remove()
        }
    }

    private fun spawnEnemy() {
        val roll = Random.nextFloat()
        val type = when {
            roll < 0.55f -> ENEMY_SCOUT
            roll < 0.85f -> ENEMY_ZIGZAG
            else -> ENEMY_TANK
        }
        val radius = when (type) {
            ENEMY_TANK -> 46f
            ENEMY_ZIGZAG -> 34f
            else -> 30f
        }
        val hp = when (type) {
            ENEMY_TANK -> 4 + level / 2
            ENEMY_ZIGZAG -> 2
            else -> 1
        }
        val speed = when (type) {
            ENEMY_TANK -> 165f + level * 14f
            ENEMY_ZIGZAG -> 250f + level * 20f
            else -> 290f + level * 26f
        }
        val x = Random.nextFloat() * (viewW - radius * 2f - 40f) + radius + 20f
        enemies.add(Enemy(x, -radius - 20f, 0f, speed, radius, hp, hp, type))
    }

    private fun spawnBoss() {
        val hp = 26 + level * 14
        enemies.add(Enemy(viewW / 2f, -120f, 190f + level * 18f, 0f, 92f, hp, hp, ENEMY_BOSS))
        floatingTexts.add(FloatingText(viewW / 2f, viewH * 0.35f, "ALERTE BOSS NIVEAU " + level, 2.0f, Color.parseColor("#FB7185")))
        sfxExplosion(big = true)
    }

    private fun onEnemyDestroyed(e: Enemy) {
        val pts = when (e.type) {
            ENEMY_BOSS -> 250
            ENEMY_TANK -> 45
            ENEMY_ZIGZAG -> 25
            else -> 15
        }
        score += pts
        if (score > bestScore) {
            bestScore = score
            isNewRecord = true
            prefs.edit().putInt("best_score", bestScore).apply()
        }
        if (e.type == ENEMY_BOSS) {
            level++
            shakeTimer = 0.3f
            spawnExplosion(e.x, e.y, Color.parseColor("#FB7185"), 36)
            sfxExplosion(big = true)
            floatingTexts.add(FloatingText(e.x, e.y, "BOSS DETRUIT +" + pts, 1.4f, Color.parseColor("#FACC15")))
            powerUps.add(PowerUp(e.x, e.y, 190f, Random.nextInt(0, 3)))
        } else {
            val col = when (e.type) {
                ENEMY_TANK -> Color.parseColor("#F59E0B")
                ENEMY_ZIGZAG -> Color.parseColor("#C084FC")
                else -> Color.parseColor("#F43F5E")
            }
            spawnExplosion(e.x, e.y, col, 14)
            sfxExplosion(big = false)
            floatingTexts.add(FloatingText(e.x, e.y, "+" + pts, 0.7f, Color.WHITE))
            if (Random.nextFloat() < 0.14f) {
                powerUps.add(PowerUp(e.x, e.y, 210f, Random.nextInt(0, 3)))
            }
        }
    }

    private fun applyPowerUp(p: PowerUp) {
        sfxPowerUp()
        when (p.type) {
            PWR_SPREAD -> {
                spreadTimer = 9f
                floatingTexts.add(FloatingText(playerX, playerY - 50f, "TRIPLE LASER !", 1.1f, Color.parseColor("#38BDF8")))
            }
            PWR_SHIELD -> {
                shieldTimer = 8f
                floatingTexts.add(FloatingText(playerX, playerY - 50f, "BOUCLIER !", 1.1f, Color.parseColor("#4ADE80")))
            }
            PWR_RAPID -> {
                rapidTimer = 8f
                floatingTexts.add(FloatingText(playerX, playerY - 50f, "TIR RAPIDE !", 1.1f, Color.parseColor("#FACC15")))
            }
        }
    }

    private fun damagePlayer() {
        if (invulnTimer > 0f) return
        if (shieldTimer > 0f) {
            shieldTimer = 0f
            invulnTimer = 1.0f
            spawnExplosion(playerX, playerY, Color.parseColor("#4ADE80"), 16)
            sfxExplosion(false)
            return
        }
        lives--
        invulnTimer = 1.6f
        shakeTimer = 0.3f
        spawnExplosion(playerX, playerY, Color.parseColor("#38BDF8"), 24)
        sfxExplosion(big = true)
        if (lives <= 0) {
            state = STATE_GAMEOVER
        }
    }

    private fun spawnExplosion(x: Float, y: Float, color: Int, count: Int) {
        for (i in 0 until count) {
            val ang = Random.nextFloat() * (2f * PI.toFloat())
            val spd = Random.nextFloat() * 340f + 70f
            val life = Random.nextFloat() * 0.35f + 0.25f
            particles.add(Particle(x, y, cos(ang) * spd, sin(ang) * spd, life, life, Random.nextFloat() * 6f + 3f, color))
        }
    }

    private fun dist(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        return hypot(x2 - x1, y2 - y1)
    }

    private fun drawEntities(canvas: Canvas) {
        // Bonus
        for (p in powerUps) {
            val col = when (p.type) {
                PWR_SPREAD -> Color.parseColor("#38BDF8")
                PWR_SHIELD -> Color.parseColor("#4ADE80")
                else -> Color.parseColor("#FACC15")
            }
            paint.color = col
            paint.style = Paint.Style.FILL
            canvas.drawCircle(p.x, p.y, 24f, paint)
            paint.color = Color.WHITE
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f
            canvas.drawCircle(p.x, p.y, 24f, paint)
            paint.style = Paint.Style.FILL
            textPaint.color = Color.parseColor("#0F172A")
            textPaint.textSize = 24f
            textPaint.textAlign = Paint.Align.CENTER
            val label = when (p.type) {
                PWR_SPREAD -> "3X"
                PWR_SHIELD -> "S"
                else -> "R"
            }
            canvas.drawText(label, p.x, p.y + 8f, textPaint)
        }

        // Projectiles
        for (b in bullets) {
            paint.color = b.color
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(b.x - 5f, b.y - 16f, b.x + 5f, b.y + 16f, 5f, 5f, paint)
        }

        // Ennemis
        for (e in enemies) {
            val col = when (e.type) {
                ENEMY_BOSS -> Color.parseColor("#FB7185")
                ENEMY_TANK -> Color.parseColor("#F59E0B")
                ENEMY_ZIGZAG -> Color.parseColor("#C084FC")
                else -> Color.parseColor("#F43F5E")
            }
            paint.color = col
            paint.style = Paint.Style.FILL
            if (e.type == ENEMY_BOSS) {
                canvas.drawRoundRect(e.x - e.radius, e.y - e.radius * 0.55f, e.x + e.radius, e.y + e.radius * 0.55f, 28f, 28f, paint)
                paint.color = Color.parseColor("#FFE4E6")
                canvas.drawCircle(e.x, e.y, 26f, paint)
                // Barre de vie du Boss
                val bw = viewW * 0.65f
                val bx = (viewW - bw) / 2f
                val by = safeTop + 115f
                paint.color = Color.parseColor("#334155")
                canvas.drawRoundRect(bx, by, bx + bw, by + 16f, 8f, 8f, paint)
                paint.color = Color.parseColor("#FB7185")
                val ratio = (e.hp.toFloat() / e.maxHp.toFloat()).coerceIn(0f, 1f)
                canvas.drawRoundRect(bx, by, bx + bw * ratio, by + 16f, 8f, 8f, paint)
            } else {
                shipPath.reset()
                shipPath.moveTo(e.x, e.y + e.radius)
                shipPath.lineTo(e.x - e.radius, e.y - e.radius * 0.7f)
                shipPath.lineTo(e.x, e.y - e.radius * 0.35f)
                shipPath.lineTo(e.x + e.radius, e.y - e.radius * 0.7f)
                shipPath.close()
                canvas.drawPath(shipPath, paint)
                if (e.maxHp > 1 && e.hp < e.maxHp) {
                    paint.color = Color.parseColor("#1E293B")
                    canvas.drawRect(e.x - 24f, e.y - e.radius - 14f, e.x + 24f, e.y - e.radius - 7f, paint)
                    paint.color = Color.parseColor("#4ADE80")
                    canvas.drawRect(e.x - 24f, e.y - e.radius - 14f, e.x - 24f + 48f * (e.hp.toFloat() / e.maxHp), e.y - e.radius - 7f, paint)
                }
            }
        }

        // Particules
        for (pt in particles) {
            paint.color = pt.color
            paint.alpha = ((pt.life / pt.maxLife) * 255).toInt().coerceIn(0, 255)
            canvas.drawCircle(pt.x, pt.y, pt.size, paint)
        }
        paint.alpha = 255

        // Textes flottants
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 30f
        for (ft in floatingTexts) {
            textPaint.color = ft.color
            textPaint.alpha = (ft.life * 255).toInt().coerceIn(0, 255)
            canvas.drawText(ft.text, ft.x, ft.y, textPaint)
        }
        textPaint.alpha = 255
    }

    private fun drawPlayer(canvas: Canvas) {
        if (invulnTimer > 0f && ((invulnTimer * 16f).toInt() % 2 == 0)) return

        // Flamme réacteur
        paint.color = Color.parseColor("#F59E0B")
        paint.style = Paint.Style.FILL
        val flame = 18f + Random.nextFloat() * 14f
        canvas.drawCircle(playerX, playerY + playerRadius + flame * 0.3f, 11f, paint)

        // Vaisseau
        shipPath.reset()
        shipPath.moveTo(playerX, playerY - playerRadius - 8f)
        shipPath.lineTo(playerX - playerRadius, playerY + playerRadius * 0.8f)
        shipPath.lineTo(playerX, playerY + playerRadius * 0.4f)
        shipPath.lineTo(playerX + playerRadius, playerY + playerRadius * 0.8f)
        shipPath.close()

        paint.color = Color.parseColor("#38BDF8")
        canvas.drawPath(shipPath, paint)
        paint.color = Color.parseColor("#E0F2FE")
        canvas.drawCircle(playerX, playerY, 11f, paint)

        // Bouclier actif
        if (shieldTimer > 0f) {
            paint.color = Color.parseColor("#4ADE80")
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 5f
            canvas.drawCircle(playerX, playerY, playerRadius + 16f, paint)
            paint.style = Paint.Style.FILL
        }
    }

    private fun drawHud(canvas: Canvas) {
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.WHITE
        textPaint.textSize = 38f
        canvas.drawText("SCORE " + score, 26f, safeTop + 50f, textPaint)

        textPaint.color = Color.parseColor("#94A3B8")
        textPaint.textSize = 26f
        canvas.drawText("NIV " + level + "  •  RECORD " + bestScore, 26f, safeTop + 86f, textPaint)

        textPaint.textSize = 32f
        val hearts = StringBuilder()
        for (i in 0 until lives.coerceAtLeast(0)) hearts.append("❤️ ")
        canvas.drawText(hearts.toString(), 26f, safeTop + 128f, textPaint)

        // Boutons Son & Pause
        paint.color = Color.parseColor("#1E293B")
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(soundRect, 18f, 18f, paint)
        canvas.drawRoundRect(pauseRect, 18f, 18f, paint)

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 34f
        textPaint.color = Color.WHITE
        canvas.drawText(if (soundEnabled) "🔊" else "🔇", soundRect.centerX(), soundRect.centerY() + 12f, textPaint)
        canvas.drawText("⏸", pauseRect.centerX(), pauseRect.centerY() + 12f, textPaint)
    }

    private fun drawMenuOverlay(canvas: Canvas) {
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.parseColor("#38BDF8")
        textPaint.textSize = 58f
        canvas.drawText("KELE-STARFIGHTER", viewW / 2f, viewH * 0.34f, textPaint)

        textPaint.color = Color.parseColor("#CBD5E1")
        textPaint.textSize = 30f
        canvas.drawText("Glisse le doigt pour piloter • Tir auto", viewW / 2f, viewH * 0.41f, textPaint)

        textPaint.color = Color.parseColor("#FACC15")
        textPaint.textSize = 34f
        canvas.drawText("🏆 Meilleur score : " + bestScore, viewW / 2f, viewH * 0.49f, textPaint)

        val btn = RectF(viewW * 0.2f, viewH * 0.56f, viewW * 0.8f, viewH * 0.65f)
        paint.color = Color.parseColor("#0EA5E9")
        canvas.drawRoundRect(btn, 28f, 28f, paint)

        textPaint.color = Color.WHITE
        textPaint.textSize = 40f
        canvas.drawText("TOUCHEZ POUR JOUER", viewW / 2f, btn.centerY() + 14f, textPaint)
    }

    private fun drawPauseOverlay(canvas: Canvas) {
        paint.color = Color.argb(175, 4, 7, 20)
        canvas.drawRect(0f, 0f, viewW, viewH, paint)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.WHITE
        textPaint.textSize = 62f
        canvas.drawText("PAUSE", viewW / 2f, viewH * 0.46f, textPaint)
        textPaint.color = Color.parseColor("#38BDF8")
        textPaint.textSize = 32f
        canvas.drawText("Touchez l'écran pour reprendre", viewW / 2f, viewH * 0.54f, textPaint)
    }

    private fun drawGameOverOverlay(canvas: Canvas) {
        paint.color = Color.argb(190, 4, 7, 20)
        canvas.drawRect(0f, 0f, viewW, viewH, paint)

        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = Color.parseColor("#FB7185")
        textPaint.textSize = 64f
        canvas.drawText("GAME OVER", viewW / 2f, viewH * 0.36f, textPaint)

        textPaint.color = Color.WHITE
        textPaint.textSize = 44f
        canvas.drawText("Score : " + score, viewW / 2f, viewH * 0.44f, textPaint)

        textPaint.color = if (isNewRecord) Color.parseColor("#4ADE80") else Color.parseColor("#FACC15")
        textPaint.textSize = 34f
        val recLabel = if (isNewRecord) "🎉 NOUVEAU RECORD : " + bestScore else "Record : " + bestScore
        canvas.drawText(recLabel, viewW / 2f, viewH * 0.50f, textPaint)

        val btn = RectF(viewW * 0.22f, viewH * 0.57f, viewW * 0.78f, viewH * 0.65f)
        paint.color = Color.parseColor("#22C55E")
        canvas.drawRoundRect(btn, 28f, 28f, paint)

        textPaint.color = Color.parseColor("#052E16")
        textPaint.textSize = 40f
        canvas.drawText("REJOUER", viewW / 2f, btn.centerY() + 14f, textPaint)
    }
}