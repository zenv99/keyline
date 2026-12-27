package pc.android

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import pc.android.home.*
import pc.android.phonelink.jmp.*
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class Keyline2247RestoreSafetyTest {
    private val pass = "synthetic-backup-pass"

    private class Phone(val root: File) {
        val data = File(root, "data").also { it.mkdirs() }
        val nb = File(data, "no_backup").also { it.mkdirs() }
        val w = SoftWrapper()
        fun backup() = KeylineCompleteBackup(nb, { w }, { w }, { w }, { w }, { w }, { w })
        fun journal(): KeylineRestoreJournal {
            val items = LinkedHashMap<String, File>()
            items["db/files_chat.db"] = File(data, "files_chat.db")
            items["pc-identity"] = File(nb, "pc-identity")
            for (n in KeylineCompleteBackup.MANAGED) items["nb/$n"] = File(nb, n)
            return KeylineRestoreJournal(File(data, "kl-restore-journal"), items)
        }
    }

    private fun phone(n: String) = Phone(File(ApplicationProvider.getApplicationContext<android.content.Context>().noBackupFilesDir, "rs-$n-" + System.nanoTime()).also { it.mkdirs() })

    private fun fill(p: Phone, tag: String) {
        File(p.data, "files_chat.db").writeText("chats-$tag")
        File(p.nb, "pc-identity").mkdirs(); File(p.nb, "pc-identity/identity.v1").writeText("id-$tag")
        val jmp = File(p.nb, "jmp").also { it.mkdirs() }
        val acc = JmpAccount("$tag@jabber.fr", "pw-$tag")
        JmpVault(jmp, p.w).saveAccount(acc)
        JmpVault(jmp, p.w).saveTexts(listOf(JmpText("t1", "+15550001111", false, "text $tag", 1_000, JmpText.State.RECEIVED)))
        File(p.nb, "pc-bridges").mkdirs(); File(p.nb, "pc-bridges/dek.wrap").writeBytes(p.w.wrap(ByteArray(32) { 7 }))
        File(p.nb, "pc-bridges/accounts.enc").writeText("bridges-$tag")
    }

    private fun snapshot(p: Phone): Map<String, String> =
        p.data.walkTopDown().filter { it.isFile && !it.path.contains("kl-restore") }.associate { it.relativeTo(p.data).path to it.readBytes().toList().toString() }

    /** Backup whose chat database is a SQLCipher-shaped file with a page HMAC made for [dbPass]. */
    private fun backup(dir: File, dbPass: String, identity: ByteArray? = null, data: ByteArray? = null): File {
        // Page 1 of a real SQLCipher 4 database (defaults: 4096 page, PBKDF2-HMAC-SHA512 256000, HMAC-SHA512) made with dbPass.
        val page = java.util.Base64.getDecoder().decode(REAL_DB).copyOfRange(0, 4096)
        if (dbPass != pass) page[4095] = (page[4095].toInt() xor 1).toByte()
        val f = File(dir, "b-" + System.nanoTime() + ".zip")
        ZipOutputStream(f.outputStream()).use { z ->
            fun put(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
            put("simplex_v1_chat.db", page); put("simplex_v1_agent.db", page)
            if (identity != null) put(KeylineFullBackup.IDENTITY_ENTRY, identity)
            if (data != null) put(KeylineCompleteBackup.DATA_ENTRY, data)
        }
        return f
    }

    private val REAL_DB = "6CAxFmqdIkamlDLVFidIf6kO7OvkBNm8FDDBDnIh5KPKIp0o332N0xkJBxUGW+Khu5BQHzXP2AGUWxmJVbcKKYgKmto6jtlhfom0o6ijArYasvsFGL8C7jqOzS19Y4rWLCJJ6kd244XE7OqFTebXD+ejlVCb/QqIJTnnncmtP/JS8FOjqY5NJsmrYupbAMCJusBTkkrmV/i8f5N7Ps9AcyCHUgh5jHwG5DX8fRdNXA34yALuDUu+xLEYTMRER8lhr2DZtvlrOBIRT1CeItV2ADmHPTEWvdftM3NAHV2xbAcB4a54wujhVQ905uqQaJiKP50UgcobLHm6GB9R4dVFwKHttQC+MSUTDGGvlUXRF519hNcO+xOL1URehsIzCW4ClOz8eE4pbJu9RY1woMMfHRUnbgiYPsOY4/t+Mivur1YK7xjjq47cNAjBKj4IO2V3hGLr6kND9gTiyt+brDdTff5NOBPKb9ZwdBeXV+AWzUJIgcx0EpsUyJwKLhzRmsAIjLH7jBD7N/Ez37un+HViZ4RDqdKyZrIDBxPB8gH0DLLInPhuzCx15r4mwuWIP9AtDGh/LvtPwNlDXzM58/QH2FlDBihwu4nLhagykzD1eZY6ewZ2qPMD+bTN283M5nj28rYHDXe/RzL+p2Eu9LFgFHhb5T8YU4S53kB0jgdxOqOC43TPzhSZUI49pSsONetyWiZN4YnSsyuS7Mvz1C8DylK4dfV6FNf15oF/gHa7GWkpGO/nMAOANAni3HlMC9DXbBqIoeIgl1b9JyXaMnLRq8pCYmAtA8YqfpDY2ef+0vII187lyidiGIptoeUDnDdv+xOUux2+yI+PXVFl34nbrEx+6EwPzrrSRHzijeTA0ZeGYq99plleb2le7coWCEtFGwNDae+PBtQ7d5A5LCqRSwgGmeFp74Fc7Q/kiTjRqTlYvA8boOS7dFgkG79YtaVZah4QL2fmMCCt5PJDbJC3+f0mmG5/mHheFsQqCxM90QGEEU8vA05ADBxVFDqeErctEqNtidXJHun5OG4clAUtHe8mQHXCoMsfbMKpD0FZ1V+qrjyB59EW7E8UsjD5/SXNKZjN3S6Uzsece4V7p7WR6dcFmJcUB1rIcoL9yf61oOhxQcxQmB2Vfm7OA2VsmXTA+DWwE1PaBS1p981gHOGsVN2GzvnEbxiQdKwJKEFwdiP6T8cKAYXUKCUFxOAPZzmlRzzuSliFJA2eqDM9EdyRUKBVihWoiPxnX9H8gExDKe57v00TxHlME6S8aVEaqX2nVEp23zlJdvcFV79z/oOVSc2DUE5XXW9G+HBVkLKzLmrIBxdYzTl4WhCntUeiMATPG7d5I9y8mqDFEogqliltcTG7ChJTxjcaEAgNuROIPClKX7XB+zb/WrK/sO3O5khCYlV9cmlOPpDat2p6gxXFwt0+FTyMlg+8n3hZQbxW3pECn+u8CmVXF0KZQf0O0fp2tQvkuqbyRQ8IdFiyrPhIdMImS0aY0PS0ggfe2RD0H3hwU+8Rw7uH3YTKTtfcfiGTxTEK2zreLQHKXJtFUSjlTdw41/R9KyHQvn8rjgxT5ynGAHdvV1gdL3osbedZI+KDpGr371RLXcp1VuUqFjrAdGdcI88MjNR5PWP4X/ccj/bErj2SGuorEv5SURGvXAE5aGsr3hESl/1WodvGOg9pdzwgxmEWFRkJP+OCxugvHmO/xKpPm9Fk1wAXYppgucap1yk50dhxv1vcEfr3ZOdd6Cz97Y4F3Z8ep+JcRnMOqj2CQlaGJ1TZjc8E6wqGqEtSbRRHtr6lJYag+3RG9o2TKn/GHvT+2bKm59K4B320Pnm3Q+PpfgkYy2FPK3/eLu1hVrlFZ400UaUm+7jy8ED9l9Qnm9zYwr2yeSM+eZ3HlW9rw2zOViQF1D8vo9E4IzMF4ajEjU/7PKEt5S8aCKYHTRuMSpHwuOajG4oSHqQZiqsWQmRQu1IbnbUvd0r1h8Vp4dhEWyrEfh704uZAUhP+eno+nmOfmaJUalVlSn9LnQgOFtyJW6sboWYmiYWtGBy/n/ng81JaNApJvPizZ6BbYXgfJ7/ee2IZFurufTcskiQIZ6XMMVsLltSxVfSrulQ8Aib1cs5wyhFeKoxaJTXI2cyPZPYtPzAMasKmJZFhMLqv996gHgwjRTS55ioCsqzv1UDG4oL0JyJ6LDbv5wHj7ShbCyrM6i833qCDte9X6T88D9Cxxgj27AcUCW53e/9/PdstyqHjdCiPgmCluznWMMWn4WN266RKGxq0Kw7QM8KneM6RJgAoElgj/0zbQGNx3miu2oxD/YMBPOtBZvKhh4yuTuWP+Hay7/XbQvvbtrX1Zt1m9lN/Z8GFk+FjOs9tt3YtbAX9YnIAl2wGG59G5PE7UL/u5oSfMvIrFbox8yFXfiOwOxQSXGB75ebaHRLOlRXhhL3B+fXet+roJJn3qR9Cf4QVaNrVFVJ+avPaMkQhfF+CTESD+rc0ttgMgR4N8ac4MDzFkhcnG0V0mRDoujDZaOxdStRbDdmvD1s8DsBKBFzb+PftazyQlBA0L+ufe315NtrQd0hSxlbgdx8eVq5e051hDL80k7bZZIYvQAYVmaKjYERbfDSI6/L5HlqJFqvQr1RmN2hG/kQ0AJroXyQIz0WVXQg4Ut3LWKx/kLWbBiTGjikpkSR0bnVwW6XE5LkJbVGHkr2i5Fwphm73Bcnv28jHUBntI/A5XGSTiRHgfkY6pp37iaqrDM7WFXBs6lHsRkwgck+2IxvXpIMhhk+4K2wZumfAWjU+Q4JQPIJSpJi/T194A+RGHZ/bW0cBd3vHyYeo60LKkZzERyvRrxLPeaoXYXT+MYlf/UuKIkylhtSWGXeC/gySSRhEd+vqZXKo8GRVqctUH5Cr0h0eRxmW0Ur3VOAJsaLH/8OvcO9lpoynPpdcRFy5VC8wKfcMRf/6N/j+D2Bv/we/NVrTc8nfRUfrU/VgBX20lJX1GkqjW7syuDrzvyFVB69Rk/vm6shURk6rNI5Vv2lDUX6bobTxNXFcrMW+hR+e5K+NvEiUXirS3F+3MuprktQHBSGBTIdwNvLZ2rD41dHlyTvc24LpPhVjcbV1TtlSjWjP2OuPpyI2MV8L/8Oe9JnCWslWZdUAP9ZWzef9BVehkepDkuHzGYcNACSQak2S67ys92gI4JS8tfuZi4J5xwnpH8kMdJ7m/tJRBwpN4V7RC+AasTGolcXxGv845qYWO0TjioWu5bE42hNLcEYRnf5ajS51fUvFJMxC38M9NgSpgWcNx9oNl3OWvKgupc0ZSkdN5lAr3qD8IWpt8oGFJkeRAJgeN4FP5n1CBXIzXBKiBCPGzFg/uvoERZ0dPALkdcA6Mu2agYGh5FmPIalKALwKkbCojB2o0+RoEEyLpnhV/rzZiR6Cc45t71OD7WsQPFOx4XquKX7/dsVoY+imaCXOoKj6s3QDi1kOnDEZDn1F7QHowwCa2bolY1l1QXrbD7SUPhiJQXzqPoMgrcreNitkdzoEJo3AX3cr8oXDIARIapDzo6ql9iTZ4y+ZeksqkIUh2+l0fazPAI7qV1bf3LfharJ9gSJ7gIdGROpcE7rQ2H1HB16MoxtiQPgaT1JXkp1yS0o6vye1x5T+ogjN3Oy3hqVLhrDwy41Z2fMvqHaT2yjZv4gt1SChXUm3E4RC27iGuRTE/tmraB79iJIOjvmYZ3CqGz/Ii1pXGeyvDs0LKCR5fM7MADCcw6CCtAw8+nRCxYIXYs/14Tt0cQJFjXAK2LH3B/IyB5unTVndKi1qVpKVZl1SjSBkQHk0ICX5HdLQGkyYMmAWcNrYu4ylM4wxtYPnW2GjJ2gNvX4AlM9PFjYl/Z7oevY/VVMCd8xfDhVK3c7MKHT5vEmO4SoV/BjbWi6C5LEVFjQVTtxXPowGdPkzEmZwN+NcxLhsKwndKDOEnZ/bRg76FfugXKvarjdh2OqCIG+6y8+KpVoZzb8WVMK0W9UR/AY/OEOy8gSHgGDdLsiBEwNT0v0xeQ3S874FA3+lztOuz5sc28bA7r797kR38HiYnzBVzNwR6Pst6vSHNhSpVZ4MGo3ea3PzQfXtykXGC0SnZzY0DYlw04R3Ny9o5AydT4M0RQdx8WgWYtx4GIjv/jbV/hpXLA2l58wCQLSeFWRNJ9UVbbHnGLQDWqKIm+832C2fW7Pna9k3luz+LTUB5AEWfYNoGAt779UtDS0aAZMjOG4i0jJZUCldQG5R2DIE6ZXRhO4o9Kmztcm7xj1zs1igaQR3/XB0TlcvwncWqLby3Z4QO+yMvinKXt5xhFz+1IpAWGjIPPtcs/Mqfg6USsjcNhMSwNbqZa39tjCOCItUbAVQ9WU7OT6nYz/0OGDOmFR5nFbfcxbCprZdomyEYJJK45epeHJfCrHdhNv5irmZLgT5phFgWfbhZIrBr39iefEuBIX+V3YAVnZI0YmlO30ZnXHoQvnupwOLPdpen1U7hz240wIFNd8dI2wxrWw84yYxfAD4ScBKk3x+LYfXw77HBXX96I8iq33R44K8phI+8YeMIhSKszRZWffAsl61ovOBIvjv7x+Q4Ekp455f41Gx4hz0a9/k9GsMmcAmvGIx2HI8eZTWf+4rbnv6zUsF+EPr9L/PPdLl4xlurxRPFRIw04ou1VvCp17Zis8sSxxl1yHPxoDP3K/TpcFLiRgceN4oIEagkC5M1KLChhXHaIIQTWH6njRcclY27Czv2S9wFF2FRtGt8DhTS/jTZXdzM5DREQmbzDMy8ASyut5CqsEB+C77L9/9odRc33i2wHRsP2mp9tvFycC7fv06CQwvPCMlfYVQZiQ/DhgCfN2bSwxX/2Kz5v+67McX2uJ0w5KUNdZ8e1I5Kn4jFe0PHCo8tKhJOVqrjBArdHBOJ8ZGhL5Xa8DcnfvleS1UddRcbkAkejdjlEg8Hv3uThwotvb5WYnoNkPtabtPw4D2IjDo9wQ8e9fnsoEdK7bQKT/m8CljKEqExdrEcCRHGTvKYH6VYImh6TGfbXU1BnBP7NdbehavjIJL6VTG8MAt5Yr2/z5PZ1BE9CqW8EqC2HFM/nitvNWARUN0DQReq7xyOAX1BNVfQUHjWqThlxP/h3Zm/kyijpD7d3+YimRfN2Gh+pfTszkKdBVyTUk7QC5CL/+OgyNEZeeuMfKp1c5mKLUP6n2a4cTyGgaZPJOrM3Jfc4ZlcEeqiEQwzs6L7w5gK2T2N3CEbPFx2ROXS8hMPX89+wBet2aH3g0gP7Rx9Ki0IAZzd7IgxykGGQAnxRLIvhrlPPyx9KQHa6NZBfnlh4qpFEQQBDw7zouWk+tm+9fJ5h/EPQE+Z3S1vdQFpqoXgdmfoQj2eEHn9t7uIFulPJsU4OBZN8O986DilCP9tq1Jk0VQp963ZCpKfrTZsQ1KLZ1a+p65bRFgP08w3N0Jql7f7MeG6PRQGxk1LceYSbX1tsYyAxNV23kbG47ATU7sIqLJhPYd/aJIzTm/1VDB254ZXpuglYJb01/Dj49yodI7YB4lm743n0PdTZ43ePgc0VTd8H58nLyrh05BUx9Fpv7fXsJHk1vnAtylBtDiheW9BJ5qpQ7fH8DxAGbEcyC1UrLGSORxpaU8Y3WwB+dldlKyx2TMHzLGugyca/RuOTWrr1vZeyUUrIOC99X6749DjDCarrizSqF6D5JHRlDwGZqT4WmpT/K8HEAInlQzFFGw8DgyJWlqTGZjAdvfpqC1P9vz83nfHBx7CgkR2JIKG89O3cpCOGZc1TCqmuvCceOTk70v79bYEpKpHAOzzSgwOuDBgG5fSkQUojjmJSHXJFqWR2053QUNd09AZbGHU2Ih1h1CUSyz//1+VwmfSYv2e7C+99ZHNPOcPlMSBhKWpn6bRUNEEmsDCmvyfBYIPmFLdp4VX+5Z41SBkzit8VkTB4V6wnbU6x8PLny7WiDDHDBHdTp7IY8Ye6YVTER+EfoCk3HQeDsTUEVOrPZRGrW1GuoZxhE3HP2St8eb/uYVE41CF7yGg7dM9ZROP3YOhiKyT5k+t2XX3h1ImdmfOg83glkeSIt6oo7KTbpBnq5KLYLsM04U259tO4jE6e7yCqOzcZ1D9ujWpGKvOVecTT9K25KKubWEyk0i7VawCbZz6QAPEFdJxsHDMc0uYyhYmDYGjcXwKM6ouH4bo6iUCwrAetZqCihq4qXTvx+fF0H3Uqil08eMdBMLslnomEI23OVWz8mFIUccQoTqTfmFEmVMgnh0Y/Vk2IAgrvq1UefwIaHNDG7az717JlkpQpE52iMDP76WBmGlp+8yn98osfdQWWt7+DUiUAhV2WUqUOTWaJleCf4pXn6O9Kcpw7VcEQykrJ822/QxcAvKhTH6FxFurV1I7kFsKHAt7V+FTp0gMxfVS1+1n01p590vxm3YIvcWOBR0qtLn0x5l8tlZkRq230MrMwuXKH3y9VLi/2UNWqt17SXd0EKS8cf6spbScBL3rA2bgGVR8WbQNq2T3vHjrIOc7NMINA7hzAKDbAtN+O+rXzzvMaj3+5uSQ98TWIOGb+2LCSauvXGFF2XolJS1Fx7Isem27PCqIT2Qzbha8Ne6a8ZdCB+zrGBXEDuWFJUkSN4BKwz+/8Q8OkSk/33MX03Nzfj9F1xmkDrTd9RsNYLe9WzwvAXocg8/h4kpRtXKXEpHgIvOBBPB6RDB3hiIc4X8RWiqjq27eymsHHWRLMYLtUAd7hbonI0bx7Gke4aqQLRiSXRKlYLAR83kudoXfCYHF3rzTywS8AtvbqdCU8CjE+0ybGaWGOVbkcYH3mMwGXWND3PbN4Xm7A/yrrpQPhDReQ3NK8wYqDbHL77tzEVdPGmT4gt7WVhomM8YghpVIXxxEqr3pM1e+B1L+tIKaUjxB1rPnry8YYoW3aK98HAVAVgBgzTxE305pihwO9BxTe1WWgkPH1g13pPrMJiDBwpdDr4gk7emZLCNimcjn+2o69VAxKFYDP/kbWfA5xwRc4rDplWWeDJomV9DoIHSuMHxpkKiV1XOAnURQ02/Go8X3XKTyzZvcxpWOsoDyzJDT5Qg1c26qpy5keuvwes7kVzW/PACrSruKBev5F1hIHti4iITEDXOAAOp0U0ya9d03vPzix/thZ3UU7BvqIj0WkEPS1fdkwhwKiqZxlbzseJtkz+FJRmWEVGzbNSDSeqR7FdM/LTWCALNTPkWwFbM6J5Zi1ugFbOfyvZGR7dEvmSpXZrQ3RSaA8/bY9Rc+CaKJ9vgEOPL5a5uarX3jtE6DE7eX+3T1nb3K4AMMtFT3eRlLpSAvklQZeD3fqa/BO6f/rHS3OtCUSaZ6iTcPkdZNODvbCpmY537YoWGjnu3CDNknhFia4n2lU/mSbkDtdNk/OBHkIyULigt1vmToz4aqA/SDlFJ+QzNXV8XMTC26D4VhD/xVGV0YXqfYY/RPm6ehs9FQNHIQWwDmzHVrHm2iR1aXd8H8fsVmiEHV77EW3sqCgC9CRHYVkw3nGuYLWY74SLg+d1Wrdbxae09ELSlgEAK3644OjIUkXJ+xUzUI2lBn8jY3bF95BRme6cq5tjYzz6YMl3Gioqb3BJNJncncYibQ0QO2TgZlfY9uzzHvIT+9Mcg/4OLdI9VpUAhT/2kHqRf7EMroJTC/XiJ6/uTX+snUG1mWL2xtVVX9G8mLxpYHWqxAt79FOEYZl/8bbAAa65YMN+8pRQ8s0wlt1Bod+5JzhuMtlNOxOSj2c+d4QpXRE5lrgqVXeHq+9+zs8IqsgPa6DGEHtoTlR07kULMALHry3Iw8ggoPyoCfThhx5UR/5Uk2znUXJvc2Elk3yKbEMMwQIjEPNCyVQpRQwWlsJ/yC7PORqMhN7Wpi8hObhtRffent0dEMYRbVlTf3T3+3Anvv6o35CS41zpnF3BiWUpBQ1eDQjqZeTu4BJJY26C+E7eMXeWgADZtIBIUvHxPn9zA7XlRJishL5xAdl8wAEBAyx1CSAc8/qInXzHJLXkUMYGz7v4PvGcOrwwKsnHAca77NDtbj05/q6HZyHJugAyAJZtG2MBDphblQq+wGC1/hZA9K3se7WeQsczTdd9jldIZ4KPn879t4/jM3aXGZN1e2GlNSGmj6RuPU+4FfjGsW8F0wcVzbse8+5uyd2fyl8OvbSXjmoIrOmEWsn/CHvCGjm3VR74u6I1m38Wr447JD1m0vuWayflw4+OzUT5d/vZ+pF+Jp9t/8u0TiaES63QWmhAQ60qUAo2Lqzi0Yq8KGX7GOFXMMl9TRSssokJC53kZv/fIdWo6dxD3K8oNN/tCw1bdfJ+q3JCwfTDapzYNGiIn9K1S7zQ0TiuqApLGAJ0YkHz+t7sHrzeTJ0g1WI/XuQryhA4TDwlZwXbhMkACDTcArIt/idrBAZma30V3MrtIS4ayL4fqK+sKR67InQydaA383BrD3YDz7F9MvWLAwEIos22If7nwh8pwZtgTobLmAP+ob3NNSq/CkjU7D/dBEkZEj3FrxDuh4Io4poON4+5X8DaAIA8eroQ+MbOuBlHf4YbDXtBzUVxKpCda50wXh6VIfeVeudN+gAbQL6wZs3QxkVwLiV9fRwfHPbgEc4pJMWhMefbOWBxytEnhXccllo5A2pRrfehurVPjJEry24uY6B1ucB7y1HaIQi0BaRj+rh/6WRBuUA18Jqd/U1b/VTk4C7pRFSWFHCtnCaa2/9/jQ6h07nhDrgdNrKjScwp1iYrbeMofl7cC5Y6vPh+4wR67XFF5K1jlIWPgBWqt3LtYOZCiCOr26gWxelx3CI1nGTRhQqblajHGayetQ/CRYQAtgX5vL5sSWUzGyOtXe909YRulSvUgNOZZDiYaKQ+M5PuAcPXmp1I3O1WG+vvJXGrvNCp04jTLR/s//pRENPV1K+idEEPe6NTWC0+Qpb60A6cFNC56HXmEIBZzNdbs6X7jYpbVaChl8r0DhCj3oWuKh8xse3uFPDmMrbuY9PkRFJ1PW4v2c0yIDeOu/5qori4f4pnEW7jepjjpHYWzbw2tskE1AzSvHvWWArqNzkIoxP0HmkeSpyXhDVQm9ynwlwdtq3YiO2fqjVIzxAFzHvsFoCidoLv8gOAMNvrtErQIFo+kKd2RKvBH5iKhxyeND7MQTJ0ui3GuSa+3slzK5KD2U/nLK4z4Nwit6+ig3n/XXd5GAMlZmF86ZEjbbgD3delxZcBMrBYVZiYzs1u/g4mZzwuNJa53a7G4fPmZz+1FLmTESZY57a92rXRmoJDuePPzmhWB+HmcUihqmOXN6WbYIlSL3DS/3Nvzud2KgvK2cz73CZVH6pD7nIeUqS53SlgJeU43qG3DxbQkUPI0T+bqQe2N2+EOe2z5tJ6Dhxx3sw4BZOascCScpf5XprNDP2Q0Lbzks6/dJAXrwGSMBjK6YqZ98DvH3iG2kSP6LMDjxInhfldMAydaPGBG3lmZQKV3rdssdJdAvUM8zdSw++paJtXqZS7AipxuuyqDpq390f9uz9M+lm05n2knL42X51P1aiJLBMH0LsYXCDScVE9ytNsxOZpqei7XD9W22ZJJtWzXQnjn/FBQBJLpijylbTBb1JaAdsp29keyDZ/DPzn0iOXKUvEjgi7b33roiR58VIUkRzly2okDQJypb7vy4dOngehtwzaMuZHsCMYtF6aKa7ROc3pk/b6TGGAuIr/D4etQ4h/R/8SrE027QKLtmp0aqm/7AT6eluVUvsWQXLOq7gQbe42nbD0T+ibUHhp6AtOqp8s1MpB9UtHlOyzW2V6rKMEqHVc1fUCq0nJ2CEs4sawzSkCUVWJwKhMD7I6qiIYU/lsuF7mrWrdoIn8OvtHikgtC3qjJRXXBj3td9D5xXZ3VvzIySLcYmL7AbmXf/UOQo67s5uQN2ga32ndhEj+sWi1TGnSfgl9wN8WqwQoATMukd5bIek7kbCih//LQvVJjAW6FkaJGIbshBNYt+YLYKBiKLNmns3Oql7AxXqIdgly0Ew9Eh1+1AvlIg1pVnlxrJntZ89leYgzKstcNLkDrWWwDnRaN8/cw1ERZ5gVkuk6KnGRg89+ev0KF5UBM9hdkauVeGJZUKu9AieYfD7+sHQwFY44q/cQeRpd99/wIdzBPfZyNZWQ63W1c24tGViPvkh4y0MssiQIzw42j8UmZPOId63rV0LFBddLYtZug0ju/e2gV4l53n7YoqJvrnIZEHve1mhOllCMVheG5q5uTwecsf8oG5hC5N1wsUZbvt/SvTDOkRqQe1kztB9G+oxYAVhd09JvjIidqsEWd595aENfNwFV8MG6rfOIVBlyDVfnIS8MkyZHiVfVzYX3V4l7pxAGOf61NuDk2ULjACxKnmDPG9EPD69hKQpjuC1dpCkK+y6cioKGZ74sXGKqXcykFPgsARf1aiXbtsFsmOOXNY3F+bjGKNrShR18Q/fv3DA94P+/oXkxeeDqzsIL5Eiv4LJcXIOutMay/ONmcg5uh46fnb+OaGSY5u+bvBop/LdSgN6mXOoJPm/iqRFcHCcHZj2U1+d1AkpnD54KdDyrGHOfh9TphIGHcRkbxeQtDOi+yOvd4GbhS9LtwNNFQ9n6vu+1vO32XlLP3CGezZyGMFnxLy0kelKAswpzBRVl54MA2lxNHNnrqgOQ8llu5CbUTBh6c7U6T+UZNbJ/JdvhhptHZYxmEz6BZjDEsmW3BIHUZRixMveLZBkFtIbMLWppX/Yv6tEVueJcSw/tT/V4GMo6a4l3qgJ9TXu2hV3N/vQ+FaWqSGmDyn4pv000sxwgWrm6jYAUQMYa2yblBLoVcP4UjjFco+6/Uen0Op8tM0Ou0JXr90I5AN1+0pUw2lPJLRsQw2qC5D0dOeY2Ixovz2MiuqFglQ/yGWJXJUjT3UvfPVHLOKJ9GuPkX7wcFLgkoZqbk5xBdN/RtSnI="

    private fun pbkdf2(secret: ByteArray, salt: ByteArray, iter: Int) =
        (org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator(org.bouncycastle.crypto.digests.SHA512Digest()).apply { init(secret, salt, iter) }
            .generateDerivedMacParameters(256) as org.bouncycastle.crypto.params.KeyParameter).key

    @Test fun wrong_password_on_a_phone_with_data_changes_nothing() {
        val p = phone("wrong"); fill(p, "mine")
        val before = snapshot(p)
        val archive = backup(p.root, pass)
        val repo = IdentityRepository(File(p.nb, "pc-identity"), p.w)
        assertEquals(KeylineRestoreGuard.WRONG_PASSWORD, KeylineRestoreGuard.checkBackup(archive, "wrong-password-123".toCharArray(), repo))
        assertNull(KeylineRestoreGuard.checkBackup(archive, pass.toCharArray(), repo))
        assertEquals(before, snapshot(p))
        assertEquals("chats-mine", File(p.data, "files_chat.db").readText())
        assertEquals("text mine", JmpVault(File(p.nb, "jmp"), p.w).texts().single().body)
    }

    @Test fun not_a_backup_is_refused_before_anything_changes() {
        val p = phone("nb"); fill(p, "mine")
        val f = File(p.root, "junk.zip")
        ZipOutputStream(f.outputStream()).use { it.putNextEntry(ZipEntry("readme.txt")); it.closeEntry() }
        assertEquals(KeylineRestoreGuard.NOT_A_BACKUP, KeylineRestoreGuard.checkBackup(f, pass.toCharArray(), IdentityRepository(File(p.nb, "pc-identity"), p.w)))
        assertEquals("chats-mine", File(p.data, "files_chat.db").readText())
    }

    @Test fun failed_restore_rolls_back_chats_identity_and_my_number() {
        val p = phone("roll"); fill(p, "mine")
        val before = snapshot(p)
        val j = p.journal()
        j.prepare(); j.markSwapping()
        // Simulated partial restore: chats replaced, My Number half replaced.
        File(p.data, "files_chat.db").writeText("chats-backup")
        File(p.nb, "pc-identity/identity.v1").writeText("id-backup")
        File(p.nb, "jmp/jmp-texts.v1").delete()
        File(p.nb, "jmp-media").mkdirs(); File(p.nb, "jmp-media/new.img").writeText("new")
        j.rollback()
        assertEquals(before, snapshot(p))
        assertFalse(File(p.nb, "jmp-media").exists())
        assertFalse(j.pending())
    }

    @Test fun interrupted_restore_is_rolled_back_on_next_start() {
        val p = phone("crash"); fill(p, "mine")
        val before = snapshot(p)
        val j = p.journal()
        j.prepare(); j.markSwapping()
        File(p.data, "files_chat.db").writeText("chats-backup")
        KeylineRestoreJournal.deleteRec(File(p.nb, "jmp"))
        // Process stopped here. Next start:
        p.journal().recover()
        assertEquals(before, snapshot(p))
        // A finished restore is kept.
        val j2 = p.journal(); j2.prepare(); j2.markSwapping()
        File(p.data, "files_chat.db").writeText("chats-backup")
        j2.markDone()
        p.journal().recover()
        assertEquals("chats-backup", File(p.data, "files_chat.db").readText())
    }

    @Test fun staged_data_does_not_touch_live_data_until_commit() {
        val src = phone("src"); fill(src, "backup")
        val archive = backup(src.root, pass, data = src.backup().exportBlob(pass.toCharArray()).blob)
        val dst = phone("dst"); fill(dst, "mine")
        val before = snapshot(dst)
        val staged = dst.backup().stage(archive, pass.toCharArray())
        assertTrue(staged.present)
        assertEquals(before, snapshot(dst))
        // Wrong password fails while staging and leaves live data alone.
        try { dst.backup().stage(archive, "wrong-password-123".toCharArray()); fail() } catch (e: pc.identity.BackupException) {}
        assertEquals(before, snapshot(dst))
        dst.backup().commitStaged(staged)
        assertEquals("backup@jabber.fr", JmpVault(File(dst.nb, "jmp"), dst.w).account()!!.bareJid)
        assertEquals("bridges-backup", File(dst.nb, "pc-bridges/accounts.enc").readText())
    }
}
