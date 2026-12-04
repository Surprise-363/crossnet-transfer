pipeline {
    agent any

    triggers {
        pollSCM('*/1 * * * *')
    }

    environment {
        FE1 = '192.168.113.103'
        FE2 = '192.168.113.104'
        BE1 = '192.168.113.105'
        BE2 = '192.168.113.106'
    }

    stages {
        stage('Build Backend') {
            steps {
                sh 'cd backend && mvn -B -q -DskipTests package'
            }
        }
        stage('Build Frontend') {
            steps {
                sh 'cd frontend && npm ci --no-audit --no-fund && npm run build'
            }
        }
        stage('Deploy Backend') {
            steps {
                sshagent(['crossnet-ssh-key']) {
                    sh 'bash deploy/deploy-backend.sh'
                }
            }
        }
        stage('Deploy Frontend') {
            steps {
                sshagent(['crossnet-ssh-key']) {
                    sh 'bash deploy/deploy-frontend.sh'
                }
            }
        }
        stage('Health Check') {
            steps {
                sh 'bash deploy/healthcheck.sh'
            }
        }
    }

    post {
        success { echo 'Release deployed to FE1/FE2 + BE1/BE2' }
        failure { echo 'Release failed, check stage logs' }
    }
}