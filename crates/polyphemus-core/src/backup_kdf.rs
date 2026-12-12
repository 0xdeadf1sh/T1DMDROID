//! Argon2id for the backup passphrase. The cipher is Kotlin's; only the key derivation is here.

use argon2::{Algorithm, Argon2, Params, Version};

use crate::CoreError;

pub const BACKUP_KEY_LEN: usize = 32;

/// Argon2id v1.3, 32-byte output. Bad parameters are `Decode`: they come from a file header.
#[uniffi::export]
pub fn backup_argon2id(
    passphrase: Vec<u8>,
    salt: Vec<u8>,
    memory_kib: u32,
    iterations: u32,
    parallelism: u32,
) -> Result<Vec<u8>, CoreError> {
    derive(&passphrase, &salt, memory_kib, iterations, parallelism)
}

fn derive(pass: &[u8], salt: &[u8], m: u32, t: u32, p: u32) -> Result<Vec<u8>, CoreError> {
    let params = Params::new(m, t, p, Some(BACKUP_KEY_LEN)).map_err(|e| CoreError::Decode {
        reason: format!("argon2 params: {e}"),
    })?;
    let mut key = vec![0u8; BACKUP_KEY_LEN];
    Argon2::new(Algorithm::Argon2id, Version::V0x13, params)
        .hash_password_into(pass, salt, &mut key)
        .map_err(|e| CoreError::Decode {
            reason: format!("argon2: {e}"),
        })?;
    Ok(key)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hex(s: &str) -> Vec<u8> {
        (0..s.len())
            .step_by(2)
            .map(|i| u8::from_str_radix(&s[i..i + 2], 16).unwrap())
            .collect()
    }

    /// phc-winner-argon2 `src/test.c`: Argon2id v=19, t=2, m=2^16 KiB, p=1, "password"/"somesalt".
    #[test]
    fn argon2id_reference_vector() {
        let key = backup_argon2id(b"password".to_vec(), b"somesalt".to_vec(), 65536, 2, 1).unwrap();
        assert_eq!(
            key,
            hex("09316115d5cf24ed5a15a31a3ba326e5cf32edc24702987c02b6566f61913cf7")
        );
    }

    #[test]
    fn salt_changes_the_key() {
        let a = backup_argon2id(b"pw".to_vec(), vec![1; 16], 64, 1, 1).unwrap();
        let b = backup_argon2id(b"pw".to_vec(), vec![2; 16], 64, 1, 1).unwrap();
        assert_eq!(a.len(), BACKUP_KEY_LEN);
        assert_ne!(a, b);
    }

    #[test]
    fn bad_parameters_are_errors_not_panics() {
        assert!(backup_argon2id(b"pw".to_vec(), vec![0; 16], 64, 0, 1).is_err());
        assert!(backup_argon2id(b"pw".to_vec(), vec![0; 16], 64, 1, 0).is_err());
        assert!(backup_argon2id(b"pw".to_vec(), vec![0; 4], 64, 1, 1).is_err());
        assert!(backup_argon2id(b"pw".to_vec(), vec![0; 16], 1, 1, 1).is_err());
    }
}
